package com.mg4.zorst.telemetry;

import java.lang.reflect.Method;

/**
 * The Power setting inside the car's Custom drive mode, as a profile: 0 Eco, 1 Normal, 2 Sport.
 * SWI69, SWI131, SWI132 and SWI173 number it 2/3/4 like the drive modes. SWI68, SWI165 and SWI133 use 1/2/3.
 */
final class CustomPower {
    static final int PROPERTY = 0x2140a18c;

    private CustomPower() {}

    static int profile(int value, String firmware) {
        boolean older = firmware != null && (firmware.startsWith("SWI68")
                || firmware.startsWith("SWI165") || firmware.startsWith("SWI133"));
        int index = value - (older ? 1 : 2);
        return index >= 0 && index <= 2 ? index : -1;
    }

    static String firmware() {
        String version = property("ro.build.mt2712.version");
        return version.isEmpty() || version.equals("0") ? property("ro.build.version.incremental") : version;
    }

    private static String property(String key) {
        try {
            Method get = Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class);
            return String.valueOf(get.invoke(null, key, ""));
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return "";
        }
    }
}
