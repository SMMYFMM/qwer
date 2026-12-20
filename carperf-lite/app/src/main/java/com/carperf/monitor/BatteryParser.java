package com.carperf.monitor;

/** 电池广播字段解析（纯函数，便于单元测试）。 */
public final class BatteryParser {

    private BatteryParser() {
    }

    public static Sampler.BatteryInfo parse(int level, int scale, int tempTenths, int voltageMv,
                                            int status, boolean present) {
        Sampler.BatteryInfo b = new Sampler.BatteryInfo();
        b.present = present;
        if (present && scale > 0 && level > 0) {
            b.pct = Math.min(100f, 100f * level / scale);
        }
        if (present && tempTenths > 0 && tempTenths < 1000) {
            b.temp = tempTenths / 10f;
        }
        if (voltageMv >= 3000 && voltageMv <= 30000) {
            b.mv = voltageMv;
        }
        b.status = status;
        return b;
    }
}
