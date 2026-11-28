package com.multispace.engine.stub

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.multispace.engine.compat.ReflectUtils
import com.multispace.engine.hook.TargetAppLoader
import com.multispace.engine.host.VirtualProcessManager
import java.util.concurrent.ConcurrentHashMap

/**
 * Multiplexed placeholder Service pool (:p0 .. :p9).
 * Instantiates target Service classes using TargetAppLoader and dispatches onCreate/onStartCommand/onBind/onDestroy.
 */
open class StubService : Service() {

    companion object {
        private const val TAG = "MS_StubService"
        const val ACTION_STOP_VIRTUAL_SERVICE = "com.multispace.action.STOP_VIRTUAL_SERVICE"
    }

    private val runningServices = ConcurrentHashMap<String, Service>()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.setExtrasClassLoader(StubService::class.java.classLoader)
        if (intent?.action == ACTION_STOP_VIRTUAL_SERVICE) {
            val svcClassName = intent.getStringExtra("ms.stub.target_service")
            if (svcClassName != null) {
                runningServices.remove(svcClassName)?.let { svc ->
                    runCatching { svc.onDestroy() }
                    Log.i(TAG, "Stopped virtual service: $svcClassName")
                }
            }
            if (runningServices.isEmpty()) {
                stopSelf(startId)
            }
            return START_NOT_STICKY
        }
        val svc = resolveOrCreateTargetService(intent) ?: return START_NOT_STICKY
        val targetIntent = extractTargetIntent(intent)
        return runCatching { svc.onStartCommand(targetIntent, flags, startId) }.getOrDefault(START_NOT_STICKY)
    }

    override fun onBind(intent: Intent?): IBinder? {
        intent?.setExtrasClassLoader(StubService::class.java.classLoader)
        val svc = resolveOrCreateTargetService(intent) ?: return null
        val targetIntent = extractTargetIntent(intent)
        return runCatching { svc.onBind(targetIntent) }.getOrNull()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        intent?.setExtrasClassLoader(StubService::class.java.classLoader)
        val svcClassName = intent?.getStringExtra("ms.stub.target_service") ?: return super.onUnbind(intent)
        val svc = runningServices[svcClassName] ?: return super.onUnbind(intent)
        val targetIntent = extractTargetIntent(intent)
        return runCatching { svc.onUnbind(targetIntent) }.getOrDefault(false)
    }

    override fun onRebind(intent: Intent?) {
        intent?.setExtrasClassLoader(StubService::class.java.classLoader)
        val svcClassName = intent?.getStringExtra("ms.stub.target_service") ?: return
        val svc = runningServices[svcClassName] ?: return
        val targetIntent = extractTargetIntent(intent)
        runCatching { svc.onRebind(targetIntent) }
    }

    private fun extractTargetIntent(wrapper: Intent?): Intent? {
        if (wrapper == null) return null
        wrapper.setExtrasClassLoader(StubService::class.java.classLoader)
        val targetIntent = wrapper.getParcelableExtra<Intent>(VirtualProcessManager.EXTRA_TARGET_INTENT) ?: wrapper
        TargetAppLoader.getTargetClassLoader()?.let { targetIntent.setExtrasClassLoader(it) }
        return targetIntent
    }

    override fun onDestroy() {
        runningServices.values.forEach { svc ->
            runCatching { svc.onDestroy() }
        }
        runningServices.clear()
        super.onDestroy()
    }

    private fun resolveOrCreateTargetService(intent: Intent?): Service? {
        if (intent == null) return null
        intent.setExtrasClassLoader(StubService::class.java.classLoader)
        val targetPkg = intent.getStringExtra(VirtualProcessManager.EXTRA_TARGET_PKG) ?: return null
        val svcClassName = intent.getStringExtra("ms.stub.target_service") ?: return null

        return runningServices.computeIfAbsent(svcClassName) { name ->
            TargetAppLoader.ensureTargetBound(targetPkg)
            val cl = TargetAppLoader.getTargetClassLoader() ?: classLoader
            val instance = cl.loadClass(name).getDeclaredConstructor().newInstance() as Service
            val targetApp = TargetAppLoader.getTargetApplication()
            val svcCtx = TargetAppLoader.createServiceContext(applicationContext, instance)
            ReflectUtils.invoke(
                instance,
                "attachBaseContext",
                arrayOf(Context::class.java),
                svcCtx
            )
            if (targetApp != null) {
                ReflectUtils.setFieldValue(instance, "mApplication", targetApp)
            }
            // Wire internal Service fields (mThread, mToken, mClassName, mActivityManager) from this StubService
            // so target Services invoking stopSelf() or startForeground() work seamlessly.
            ReflectUtils.getFieldValue(this, "mThread")?.let { ReflectUtils.setFieldValue(instance, "mThread", it) }
            ReflectUtils.getFieldValue(this, "mToken")?.let { ReflectUtils.setFieldValue(instance, "mToken", it) }
            ReflectUtils.getFieldValue(this, "mActivityManager")?.let { ReflectUtils.setFieldValue(instance, "mActivityManager", it) }
            ReflectUtils.setFieldValue(instance, "mClassName", name)
            instance.onCreate()
            Log.i(TAG, "Created virtual service: $name")
            instance
        }
    }

    class P0 : StubService()
    class P1 : StubService()
    class P2 : StubService()
    class P3 : StubService()
    class P4 : StubService()
    class P5 : StubService()
    class P6 : StubService()
    class P7 : StubService()
    class P8 : StubService()
    class P9 : StubService()
}
