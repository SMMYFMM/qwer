package com.carperf.monitor;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.TrafficStats;
import android.os.SystemClock;

/** 基于 TrafficStats 计算整机上下行速率，并识别当前网络类型。 */
public class NetReader {

    public static class NetData {
        public long rxBps = -1;
        public long txBps = -1;
        public String type = "";
        public boolean available = false;
    }

    private long prevRx = -1;
    private long prevTx = -1;
    private long prevElapsed = 0;
    private final ConnectivityManager cm;

    public NetReader(Context context) {
        cm = (ConnectivityManager) context.getApplicationContext()
                .getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    public NetData read() {
        NetData d = new NetData();
        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();
        long now = SystemClock.elapsedRealtime();
        if (rx == TrafficStats.UNSUPPORTED || tx == TrafficStats.UNSUPPORTED) {
            d.available = false;
            prevRx = -1;
        } else {
            d.available = true;
            if (prevRx >= 0 && now > prevElapsed) {
                long dt = now - prevElapsed;
                long drx = Math.max(0, rx - prevRx);
                long dtx = Math.max(0, tx - prevTx);
                d.rxBps = drx * 1000L / dt;
                d.txBps = dtx * 1000L / dt;
            }
            prevRx = rx;
            prevTx = tx;
            prevElapsed = now;
        }
        d.type = currentType();
        return d;
    }

    private String currentType() {
        try {
            NetworkInfo ni = cm == null ? null : cm.getActiveNetworkInfo();
            if (ni == null || !ni.isConnected()) {
                return "无网络";
            }
            switch (ni.getType()) {
                case ConnectivityManager.TYPE_WIFI:
                    return "Wi-Fi";
                case ConnectivityManager.TYPE_ETHERNET:
                    return "以太网";
                case ConnectivityManager.TYPE_MOBILE:
                    return "蜂窝网络";
                case ConnectivityManager.TYPE_VPN:
                    return "VPN";
                default:
                    String name = ni.getTypeName();
                    return name == null || name.isEmpty() ? "其他" : name;
            }
        } catch (Exception e) {
            return "未知";
        }
    }
}
