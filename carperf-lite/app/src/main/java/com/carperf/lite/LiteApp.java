package com.carperf.lite;

import android.app.Application;

import com.carperf.util.Prefs;

/** 应用入口：预初始化友盟统计；已同意免责声明的用户直接完成初始化。 */
public class LiteApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        UmengAnalytics.preInit(this);
        Prefs prefs = Prefs.get(this);
        if (prefs.disclaimerAccepted()) {
            UmengAnalytics.init(this);
        }
    }
}
