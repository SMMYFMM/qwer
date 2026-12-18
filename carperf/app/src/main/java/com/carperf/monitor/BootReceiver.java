package com.carperf.monitor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import com.carperf.util.Prefs;

/** 开机自动恢复监控：按设置自动开始记录，并恢复悬浮窗。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action);
        boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if (!boot && !updated) {
            return;
        }
        Prefs p = Prefs.get(context);
        if (boot && p.autoRecordOnBoot()) {
            p.setRecording(true);
        }
        boolean overlayWanted = p.overlayEnabled() && Settings.canDrawOverlays(context);
        if (p.recording() || overlayWanted) {
            MonitorService.start(context);
        }
    }
}
