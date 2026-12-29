package com.mg4.zorst.audio;

import com.mg4.zorst.audio.engine.EngineRenderer;
import com.mg4.zorst.telemetry.DriveSignal;

/**
 * Stereo cabin perspective after the complete mix. One instance per audio stream.
 * Load opens both the level and the tone, as it does through a firewall. A steady light load
 * recedes further and loses its lowest octave, so a motorway cruise does not drone.
 */
final class CabinMix {
    private static final double RATE = EngineRenderer.RATE;
    // Eco, Normal, Sport.
    private static final double[] FLOOR = {.12, .16, .24};
    private static final double[] CLOSED_HZ = {300, 360, 480};
    private static final double[] OPEN_HZ = {900, 1400, 2800};
    private static final double[] ATTACK = {slew(60), slew(38), slew(22)};
    private static final double[] RELEASE = {slew(300), slew(240), slew(190)};
    private static final double BLEND = slew(20);
    private static final double DAMPING = 1.3;
    private double bassL, bassR, lowL, bandL, lowR, bandR, wet, gain;
    private double tone, bass = pole(38);
    private double average, settled;
    private boolean started;

    private static double pole(double hz) { return 1 - Math.exp(-2 * Math.PI * hz / RATE); }
    private static double slew(double ms) { return 1 - Math.exp(-1000 / (RATE * ms)); }

    private static boolean audible(DriveSignal s, long now) {
        if (!s.ready || !Float.isFinite(s.speedKmh)) return false;
        if (s.sampleMs == 0 && s.gear == -1) return true; // The parked test screen has no live gear.
        if (s.sampleMs != 0 && (now - s.sampleMs > 400 || now < s.sampleMs)) return false;
        // An unreadable gear must not silence a car that is clearly being driven.
        return s.gear == 4 || s.gear < 0 && s.speedKmh > 5;
    }

    private void settle(double load, double speed, double dt) {
        average += (load - average) * Math.min(1, dt / 3);
        boolean steady = speed > 30 && load < .45 && Math.abs(load - average) < .07;
        settled = Math.max(0, Math.min(1, settled + (steady ? dt / 5 : -dt / .1)));
    }

    void apply(short[] pcm, int samples, int profile, DriveSignal signal, double load, long now) {
        boolean enabled = profile >= 0;
        if (!started) {
            wet = enabled ? 1 : 0;
            started = true;
        }
        if (!enabled && wet == 0) return;
        double level = 0, toneTarget = tone, bassTarget = bass;
        if (enabled && audible(signal, now)) {
            settle(load, signal.speedKmh, samples / 2 / RATE);
            double moving = Math.min(1, signal.speedKmh / 5.);
            level = Math.max(moving, Math.min(1, load * 4))
                    * (FLOOR[profile] + (1 - FLOOR[profile]) * Math.pow(load, .85)) * (1 - .55 * settled);
            double hz = CLOSED_HZ[profile] + (OPEN_HZ[profile] - CLOSED_HZ[profile]) * Math.pow(load, .7);
            toneTarget = Math.tan(Math.PI * hz * (1 - .3 * settled) / RATE);
            bassTarget = pole(38 + 30 * settled);
        }
        if (tone == 0) tone = toneTarget;
        double rate = level == 0 ? BLEND : level > gain ? ATTACK[profile] : RELEASE[profile];
        for (int i = 0; i < samples; i += 2) {
            wet += ((enabled ? 1 : 0) - wet) * BLEND;
            gain += (level - gain) * rate;
            tone += (toneTarget - tone) * rate;
            bass += (bassTarget - bass) * BLEND;
            double left = pcm[i], right = pcm[i + 1];
            bassL += (left - bassL) * bass;
            bassR += (right - bassR) * bass;
            // Two-pole low-pass that stays stable while its cutoff follows the pedal.
            double scale = 1 / (1 + tone * (tone + DAMPING));
            double b = (bandL + tone * (left - bassL - lowL)) * scale, l = lowL + tone * b;
            bandL = 2 * b - bandL;
            lowL = 2 * l - lowL;
            double outL = l;
            b = (bandR + tone * (right - bassR - lowR)) * scale;
            l = lowR + tone * b;
            bandR = 2 * b - bandR;
            lowR = 2 * l - lowR;
            pcm[i] = sample(left, outL);
            pcm[i + 1] = sample(right, l);
        }
        if (!enabled && wet < .00001)
            wet = bassL = bassR = lowL = bandL = lowR = bandR = gain = tone = average = settled = 0;
    }

    private short sample(double dry, double filtered) {
        double value = dry + (gain * filtered - dry) * wet;
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
    }
}
