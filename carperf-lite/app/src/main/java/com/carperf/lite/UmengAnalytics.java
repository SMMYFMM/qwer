package com.carperf.lite;

import android.content.Context;

import com.carperf.util.Prefs;
import com.umeng.analytics.MobclickAgent;
import com.umeng.commonsdk.UMConfigure;

/** 友盟+ U-App 统计封装：仅在用户同意免责声明后初始化并上报匿名使用统计。 */
public final class UmengAnalytics {

    /** AppKey 通过 local.properties 或环境变量在构建时注入，不保存在仓库源码中。 */
    public static final String CHANNEL = "carperf";

    private static boolean initialized = false;

    private UmengAnalytics() {
    }

    private static boolean hasAppKey() {
        return BuildConfig.UMENG_APP_KEY != null && !BuildConfig.UMENG_APP_KEY.trim().isEmpty();
    }

    /** 同意前只调用 preInit，不进行任何数据采集。 */
    public static synchronized void preInit(Context context) {
        if (!hasAppKey()) {
            return;
        }
        try {
            UMConfigure.preInit(context.getApplicationContext(), BuildConfig.UMENG_APP_KEY, CHANNEL);
        } catch (Throwable ignored) {
        }
    }

    /** 用户同意免责声明后初始化统计 SDK；可重复调用。 */
    public static synchronized void init(Context context) {
        if (initialized || !hasAppKey()) {
            return;
        }
        Prefs prefs = Prefs.get(context.getApplicationContext());
        if (!prefs.disclaimerAccepted()) {
            return;
        }
        try {
            Context app = context.getApplicationContext();
            UMConfigure.submitPolicyGrantResult(app, true);
            UMConfigure.preInit(app, BuildConfig.UMENG_APP_KEY, CHANNEL);
            UMConfigure.init(app, BuildConfig.UMENG_APP_KEY, CHANNEL, UMConfigure.DEVICE_TYPE_PHONE, null);
            initialized = true;
        } catch (Throwable ignored) {
        }
    }

    public static void onResume(Context context) {
        init(context);
        if (initialized) {
            try {
                MobclickAgent.onResume(context);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void onPause(Context context) {
        if (initialized) {
            try {
                MobclickAgent.onPause(context);
            } catch (Throwable ignored) {
            }
        }
    }
}
