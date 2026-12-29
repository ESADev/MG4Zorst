package com.mg4.zorst.audio;

import com.mg4.zorst.audio.engine.EngineRenderer;
import com.mg4.zorst.telemetry.DriveSignal;

/** Stereo cabin perspective after the complete mix. One instance per audio stream. */
final class CabinMix {
    private static final double RATE = EngineRenderer.RATE;
    private static final double BASS = pole(38);
    private static final double TREBLE = pole(1250);
    private static final double BLEND = slew(20);
    private static final double RELEASE = slew(220);
    private static final double[] ATTACK = {slew(100), slew(65), slew(40)};
    private double bassL, bassR, toneL, toneR, wet, gain;
    private boolean started;

    private static double pole(double hz) { return 1 - Math.exp(-2 * Math.PI * hz / RATE); }
    private static double slew(double ms) { return 1 - Math.exp(-1000 / (RATE * ms)); }

    // At cruise the engine recedes. Positive power also follows ACC with the pedal released.
    // Signed regeneration never adds drive load. The parked test screen has no live gear.
    private static double target(DriveSignal s, long now) {
        if (!s.ready || !Float.isFinite(s.speedKmh)) return 0;
        if (s.sampleMs != 0 && (now - s.sampleMs > 400 || now < s.sampleMs)) return 0;
        boolean preview = s.sampleMs == 0 && s.gear == -1;
        if (!preview && s.gear != 4) return 0;
        double load = Math.max(s.throttle01, Math.max(0, s.powerSigned));
        double moving = Math.min(1, s.speedKmh / 5.);
        return Math.max(moving, Math.min(1, load * 4)) * (.16 + .84 * load);
    }

    void apply(short[] pcm, int samples, int profile, DriveSignal signal, long now) {
        boolean enabled = profile >= 0;
        if (!started) {
            wet = enabled ? 1 : 0;
            started = true;
        }
        if (!enabled && wet == 0) return;
        double level = enabled ? target(signal, now) : 0;
        double rate = level == 0 ? BLEND : level > gain ? ATTACK[profile] : RELEASE;
        for (int i = 0; i < samples; i += 2) {
            wet += ((enabled ? 1 : 0) - wet) * BLEND;
            gain += (level - gain) * rate;
            double left = pcm[i], right = pcm[i + 1];
            bassL += (left - bassL) * BASS;
            bassR += (right - bassR) * BASS;
            toneL += (left - bassL - toneL) * TREBLE;
            toneR += (right - bassR - toneR) * TREBLE;
            pcm[i] = sample(left, toneL);
            pcm[i + 1] = sample(right, toneR);
        }
        if (!enabled && wet < .00001) wet = bassL = bassR = toneL = toneR = gain = 0;
    }

    private short sample(double dry, double filtered) {
        double value = dry + (gain * filtered - dry) * wet;
        return (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, value));
    }
}
