package com.multispace.engine.proxy;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.util.Log;

import com.multispace.engine.VirtualCore;
import com.multispace.protocol.AdBlockProfile;

/**
 * Clean-room container-scoped Ad Hygiene Engine (广告净化).
 * Filters known third-party mobile ad SDK splash/interstitial Activities inside the clone sandbox
 * and reports live blocked counts back to the host UI.
 */
public final class AdBlockEngine {
    private static final String TAG = "MS_AdBlock";

    private static final String[] AD_COMPONENT_PREFIXES = new String[]{
            "com.bytedance.sdk.openadsdk.",
            "com.qq.e.ads.",
            "com.kwad.sdk.",
            "com.baidu.mobads.",
            "com.google.android.gms.ads.",
            "com.mbridge.msdk.",
            "com.sigmob.sdk.",
            "com.anythink.core.",
            "com.beizi.ad.",
            "com.jd.ad.sdk.",
            "com.multispace.targettest.MockAdSplashActivity"
    };

    private AdBlockEngine() {}

    public static boolean isAdBlockEnabled(VirtualCore core) {
        if (core == null) return false;
        AdBlockProfile cfg = core.getEnvStore().loadConfig().getAdBlock();
        return cfg != null && cfg.getEnabled();
    }

    public static boolean isKnownAdComponent(String className) {
        if (className == null || className.isEmpty()) return false;
        for (String prefix : AD_COMPONENT_PREFIXES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    public static boolean shouldBlockIntent(Intent intent, VirtualCore core) {
        if (intent == null || !isAdBlockEnabled(core)) return false;
        ComponentName cn = intent.getComponent();
        if (cn != null && isKnownAdComponent(cn.getClassName())) {
            int count = core.getEnvStore().incrementStat("ads_blocked", 1);
            Log.i(TAG, "Blocked ad component launch: " + cn.getClassName() + " (total=" + count + ")");
            return true;
        }
        return false;
    }

    public static boolean maybeDismissAdActivity(Activity activity) {
        if (activity == null) return false;
        VirtualCore core = VirtualCore.get();
        if (!isAdBlockEnabled(core)) return false;
        AdBlockProfile cfg = core.getEnvStore().loadConfig().getAdBlock();
        if (cfg != null && !cfg.getSkipSplashAds()) return false;
        String cls = activity.getClass().getName();
        if (isKnownAdComponent(cls)) {
            int count = core.getEnvStore().incrementStat("ads_blocked", 1);
            Log.i(TAG, "Auto-dismissed splash/interstitial ad Activity: " + cls + " (total=" + count + ")");
            try {
                activity.finish();
            } catch (Throwable ignored) {}
            return true;
        }
        return false;
    }
}
