package io.github.watchlink.healthsync;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Skin temperature in Celsius; no conversion to core temperature or an invented baseline. */
public final class WristTemperature {
    public static int centiCelsius(double celsius) {
        if(!Double.isFinite(celsius)||celsius<20||celsius>42)throw new IllegalArgumentException("WRIST_VALUE");
        return BigDecimal.valueOf(celsius).multiply(BigDecimal.valueOf(100)).setScale(0,RoundingMode.HALF_UP).intValueExact();
    }
    private WristTemperature() {}
}
