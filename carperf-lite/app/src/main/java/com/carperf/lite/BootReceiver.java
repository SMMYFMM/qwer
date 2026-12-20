package com.carperf.lite;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import com.carperf.util.Prefs;

/** 车机开机或应用覆盖升级后，如果悬浮窗开关处于开启状态，自动恢复悬浮窗服务。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null || intent.getAction() == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        Prefs prefs = Prefs.get(context);
        if (!prefs.overlayEnabled() || !prefs.autoStartOnBoot()
                || !Settings.canDrawOverlays(context)) {
            return;
        }
        Intent service = new Intent(context, OverlayService.class)
                .setAction(OverlayService.ACTION_SYNC);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                ContextCompat.startForegroundService(context, service);
            } else {
                context.startService(service);
            }
        } catch (Throwable ignored) {
        }
    }
}
