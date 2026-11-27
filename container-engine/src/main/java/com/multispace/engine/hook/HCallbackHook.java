package com.multispace.engine.hook;

import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Message;
import android.util.Log;

import com.multispace.engine.compat.AndroidVersionCompat;
import com.multispace.engine.compat.ReflectUtils;
import com.multispace.engine.host.VirtualProcessManager;

import java.util.List;

/**
 * Hooks ActivityThread.mH.mCallback across Android 7 ~ Android 15:
 * - API 24~27: LAUNCH_ACTIVITY (100)
 * - API 28~34: EXECUTE_TRANSACTION (159) via ClientTransaction.getCallbacks()
 * - API 35+:   EXECUTE_TRANSACTION (159) via ClientTransaction.getTransactionItems()
 */
public final class HCallbackHook implements Handler.Callback {
    private static final String TAG = "MS_HCallback";
    private static final int LAUNCH_ACTIVITY = 100;
    private static final int EXECUTE_TRANSACTION = 159;

    private final Handler.Callback origCallback;

    private HCallbackHook(Handler.Callback origCallback) {
        this.origCallback = origCallback;
    }

    public static void install() {
        try {
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
            if (at == null) return;
            Handler mH = (Handler) ReflectUtils.getFieldValue(at, "mH");
            if (mH == null) return;

            Handler.Callback existing = (Handler.Callback) ReflectUtils.getFieldValue(mH, "mCallback");
            if (existing instanceof HCallbackHook) return;

            ReflectUtils.setFieldValue(mH, "mCallback", new HCallbackHook(existing));
            Log.i(TAG, "ActivityThread.mH Callback installed (API " + Build.VERSION.SDK_INT + ").");
        } catch (Throwable t) {
            Log.e(TAG, "Failed to install HCallbackHook", t);
        }
    }

    @Override
    public boolean handleMessage(Message msg) {
        try {
            if (msg.what == LAUNCH_ACTIVITY && msg.obj != null) {
                handleLegacyLaunchActivity(msg.obj);
            } else if (msg.what == EXECUTE_TRANSACTION && msg.obj != null) {
                handleExecuteTransaction(msg.obj);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error handling ActivityThread message " + msg.what, t);
        }
        return origCallback != null && origCallback.handleMessage(msg);
    }

    private void handleLegacyLaunchActivity(Object activityClientRecord) {
        Intent stubIntent = (Intent) ReflectUtils.getFieldValue(activityClientRecord, "intent");
        if (stubIntent == null || !stubIntent.hasExtra(VirtualProcessManager.EXTRA_TARGET_INTENT)) {
            return;
        }
        stubIntent.setExtrasClassLoader(HCallbackHook.class.getClassLoader());
        Intent targetIntent = stubIntent.getParcelableExtra(VirtualProcessManager.EXTRA_TARGET_INTENT);
        ActivityInfo targetInfo = stubIntent.getParcelableExtra(VirtualProcessManager.EXTRA_TARGET_ACTIVITY_INFO);
        String targetPkg = stubIntent.getStringExtra(VirtualProcessManager.EXTRA_TARGET_PKG);

        if (targetIntent != null && targetPkg != null) {
            TargetAppLoader.ensureTargetBound(targetPkg);
            ReflectUtils.setFieldValue(activityClientRecord, "intent", targetIntent);
            if (targetInfo != null) {
                ReflectUtils.setFieldValue(activityClientRecord, "activityInfo", targetInfo);
            }
            Object loadedApk = TargetAppLoader.getTargetLoadedApk();
            if (loadedApk != null) {
                ReflectUtils.setFieldValue(activityClientRecord, "packageInfo", loadedApk);
            }
        }
    }

    private void handleExecuteTransaction(Object clientTransaction) {
        List<Object> items = AndroidVersionCompat.extractTransactionItems(clientTransaction);
        for (Object item : items) {
            if (item == null) continue;
            if (!"android.app.servertransaction.LaunchActivityItem".equals(item.getClass().getName())) {
                continue;
            }
            Intent stubIntent = (Intent) ReflectUtils.getFieldValue(item, "mIntent");
            if (stubIntent == null || !stubIntent.hasExtra(VirtualProcessManager.EXTRA_TARGET_INTENT)) {
                continue;
            }
            stubIntent.setExtrasClassLoader(HCallbackHook.class.getClassLoader());
            Intent targetIntent = stubIntent.getParcelableExtra(VirtualProcessManager.EXTRA_TARGET_INTENT);
            ActivityInfo targetInfo = stubIntent.getParcelableExtra(VirtualProcessManager.EXTRA_TARGET_ACTIVITY_INFO);
            String targetPkg = stubIntent.getStringExtra(VirtualProcessManager.EXTRA_TARGET_PKG);

            if (targetIntent != null && targetPkg != null) {
                TargetAppLoader.ensureTargetBound(targetPkg);
                ActivityInfo freshInfo = resolveFreshActivityInfo(stubIntent, targetInfo, targetIntent);

                // 1. Android 9~11 (API 28~30): LaunchActivityItem creates ActivityClientRecord in execute()
                ReflectUtils.setFieldValue(item, "mIntent", targetIntent);
                if (freshInfo != null) {
                    ReflectUtils.setFieldValue(item, "mInfo", freshInfo);
                }

                // 2. Android 12~17 (API 31+): LaunchActivityItem.preExecute() ALREADY created and stored
                //    ActivityClientRecord in ActivityThread.mLaunchingActivities before EXECUTE_TRANSACTION!
                patchLaunchingActivityRecord(clientTransaction, item, targetIntent, freshInfo);

                Log.i(TAG, "Restored target LaunchActivityItem -> " + targetIntent.getComponent());
            }
        }
        // 3. Version-agnostic Android 15/16/17 safety net: even if ClientTransaction layout changes
        //    on an OEM ROM, scan mLaunchingActivities directly for any unpatched stub records!
        sweepUnpatchedLaunchingActivities();
    }

    private ActivityInfo resolveFreshActivityInfo(Intent stubIntent, ActivityInfo fallbackInfo, Intent targetIntent) {
        try {
            com.multispace.engine.VirtualCore core = com.multispace.engine.VirtualCore.get();
            if (core != null) {
                String cls = stubIntent.getStringExtra(VirtualProcessManager.EXTRA_TARGET_ACTIVITY_CLASS);
                if (cls == null && targetIntent.getComponent() != null) {
                    cls = targetIntent.getComponent().getClassName();
                }
                ActivityInfo local = core.getPackageParser().findActivityInfo(cls);
                if (local != null) return local;
            }
        } catch (Throwable ignored) {}
        return fallbackInfo;
    }

    @SuppressWarnings("unchecked")
    private void sweepUnpatchedLaunchingActivities() {
        try {
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
            if (at == null) return;
            java.util.Map<Object, Object> map =
                    (java.util.Map<Object, Object>) ReflectUtils.getFieldValue(at, "mLaunchingActivities");
            if (map == null || map.isEmpty()) return;
            for (Object record : map.values()) {
                if (record == null) continue;
                Object intentObj = ReflectUtils.getFieldValue(record, "intent");
                if (!(intentObj instanceof Intent)) continue;
                Intent stubIntent = (Intent) intentObj;
                if (!stubIntent.hasExtra(VirtualProcessManager.EXTRA_TARGET_INTENT)) continue;
                stubIntent.setExtrasClassLoader(HCallbackHook.class.getClassLoader());
                Intent targetIntent = stubIntent.getParcelableExtra(VirtualProcessManager.EXTRA_TARGET_INTENT);
                ActivityInfo fallbackInfo = stubIntent.getParcelableExtra(VirtualProcessManager.EXTRA_TARGET_ACTIVITY_INFO);
                String targetPkg = stubIntent.getStringExtra(VirtualProcessManager.EXTRA_TARGET_PKG);
                if (targetIntent != null && targetPkg != null) {
                    TargetAppLoader.ensureTargetBound(targetPkg);
                    ActivityInfo freshInfo = resolveFreshActivityInfo(stubIntent, fallbackInfo, targetIntent);
                    applyRecordPatch(record, targetIntent, freshInfo);
                    Log.i(TAG, "Swept & patched launching ActivityClientRecord -> " + targetIntent.getComponent());
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "sweepUnpatchedLaunchingActivities warning", t);
        }
    }

    private void applyRecordPatch(Object record, Intent targetIntent, ActivityInfo targetInfo) {
        ReflectUtils.setFieldValue(record, "intent", targetIntent);
        if (targetInfo != null) {
            ReflectUtils.setFieldValue(record, "activityInfo", targetInfo);
        }
        Object loadedApk = TargetAppLoader.getTargetLoadedApk();
        if (loadedApk != null) {
            ReflectUtils.setFieldValue(record, "packageInfo", loadedApk);
        }
    }

    private void patchLaunchingActivityRecord(
            Object clientTransaction,
            Object launchItem,
            Intent targetIntent,
            ActivityInfo targetInfo
    ) {
        try {
            Object token = AndroidVersionCompat.extractActivityToken(clientTransaction, launchItem);
            if (token == null) return;
            Class<?> atClass = ReflectUtils.findClass("android.app.ActivityThread");
            Object at = ReflectUtils.invokeStatic(atClass, "currentActivityThread", new Class<?>[0]);
            if (at == null) return;

            Object record = ReflectUtils.invoke(
                    at,
                    "getLaunchingActivity",
                    new Class<?>[]{android.os.IBinder.class},
                    token
            );
            if (record == null) {
                @SuppressWarnings("unchecked")
                java.util.Map<Object, Object> map =
                        (java.util.Map<Object, Object>) ReflectUtils.getFieldValue(at, "mLaunchingActivities");
                if (map != null) record = map.get(token);
            }
            if (record != null) {
                applyRecordPatch(record, targetIntent, targetInfo);
                Log.i(TAG, "Patched Android 12+ mLaunchingActivities record -> " + targetIntent.getComponent());
            }
        } catch (Throwable t) {
            Log.w(TAG, "patchLaunchingActivityRecord warning", t);
        }
    }
}
