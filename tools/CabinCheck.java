package com.mg4.zorst.telemetry;

import android.content.SharedPreferences;
import com.mg4.zorst.audio.ZorstSynthEngine;
import com.mg4.zorst.audio.engine.EnginePowertrain;
import com.mg4.zorst.audio.engine.EngineRenderer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import javax.sound.sampled.*;

/** Run on the desktop with assertions enabled. Optionally write Eco, Normal, Sport PCM to a WAV. */
public final class CabinCheck {
    private static final Map<String, Object> values = new HashMap<>();

    private static <T> T prefs(Class<T> api) {
        return api.cast(Proxy.newProxyInstance(api.getClassLoader(), new Class<?>[]{api}, (self, method, args) -> {
            String name = method.getName();
            if (name.equals("getAll")) return values;
            if (name.equals("apply")) return null;
            if (name.equals("remove")) { values.remove(args[0]); return self; }
            if (name.equals("contains")) return values.containsKey(args[0]);
            if (name.startsWith("get")) return values.getOrDefault(args[0], args[1]);
            if (!name.startsWith("put")) throw new AssertionError(name);
            values.put((String)args[0], args[1]);
            return self;
        }));
    }

    private static void load() { EngineConfig.loadPreferences(prefs(SharedPreferences.class)); }
    private static void save() { EngineConfig.savePreferences(prefs(SharedPreferences.Editor.class)); }

    private static double level(int mode, int gear, float pedal, float power, float speed) {
        SignalState.setSignal(pedal, Math.max(0, -power), speed, true, gear, mode, power);
        SignalState.setMasterVolume(EngineConfig.snapshot().outputVolume);
        ZorstSynthEngine synth = new ZorstSynthEngine(44100);
        short[] block = new short[512];
        double sum = 0;
        for (int b = 0; b < 420; b++) {
            synth.render(block, 256);
            if (b >= 270) for (short v : block) sum += (double)v * v;
        }
        return Math.sqrt(sum / 76800);
    }

    /** RMS of each 23 ms window while the pedal steps from one value to another after two seconds. */
    private static double[] step(int mode, float from, float to, float speed, double seconds) {
        SignalState.setMasterVolume(EngineConfig.snapshot().outputVolume);
        ZorstSynthEngine synth = new ZorstSynthEngine(44100);
        int start = 344, windows = (int)(seconds * 43);
        double[] rms = new double[windows + 1];
        short[] block = new short[512];
        for (int b = 0; b < start + windows * 4; b++) {
            float pedal = b < start ? from : to;
            SignalState.setSignal(pedal, 0, speed, true, 4, mode, pedal);
            if (b == 0) SignalState.setMasterVolume(EngineConfig.snapshot().outputVolume);
            synth.render(block, 256);
            int w = b < start ? 0 : 1 + (b - start) / 4;
            if (b >= start - 64) for (short v : block) rms[w] += (double)v * v / (w == 0 ? 32768 : 2048);
        }
        for (int i = 0; i < rms.length; i++) rms[i] = Math.sqrt(rms[i]);
        return rms;
    }

    private static int halfway(double[] rms) {
        double end = 0;
        for (int i = rms.length - 10; i < rms.length; i++) end += rms[i] / 10;
        for (int i = 1; i < rms.length; i++)
            if (Math.abs(rms[i] - rms[0]) >= Math.abs(end - rms[0]) / 2) return i * 23;
        throw new AssertionError("no response");
    }

    /** Share of energy above about 1 kHz, after two high-pass stages. */
    private static double brightness(int mode) {
        SignalState.setSignal(.7f, 0, 50, true, 4, mode, .7f);
        SignalState.setMasterVolume(EngineConfig.snapshot().outputVolume);
        ZorstSynthEngine synth = new ZorstSynthEngine(44100);
        short[] block = new short[512];
        double low = 0, low2 = 0, high = 0, all = 0;
        for (int b = 0; b < 500; b++) {
            synth.render(block, 256);
            for (int i = 0; b > 200 && i < 512; i += 2) {
                low += (block[i] - low) * .133;
                double once = block[i] - low;
                low2 += (once - low2) * .133;
                high += (once - low2) * (once - low2);
                all += (double)block[i] * block[i];
            }
        }
        return high / all;
    }

    /** A full-throttle run must shift up through the box and never hang on the rev limiter. */
    private static void fullThrottle() {
        for (int profile = 0; profile < 3; profile++) for (double pedal : new double[]{.7, .86, 1}) {
            EnginePowertrain box = new EnginePowertrain();
            box.setGearCount(6);
            box.setCabin(profile);
            EngineRenderer.State state = new EngineRenderer.State();
            double speed = 0;
            int shifts = 0, last = 1, limited = 0;
            for (long ms = 0; speed < 158; ms += 8) {
                speed += Math.min(3.8, 88 / Math.max(1, speed / 3.6)) * 3.6 * pedal * .008;
                box.tick(.008, 1_000_000_000L + ms * 1_000_000, speed, pedal, true, false,
                        profile == 0 ? 3 : profile == 1 ? 0 : 1, 7000);
                box.copyTo(state);
                if (state.limiter) limited++;
                if (box.gear() != last) {
                    assert box.gear() > last : "hunting in profile " + profile + " at pedal " + pedal;
                    last = box.gear();
                    shifts++;
                }
            }
            System.out.printf("profile %d pedal %.2f: %d upshifts, limiter %d ms%n", profile, pedal, shifts, limited * 8);
            assert limited == 0 && shifts >= 2;
        }
    }

    /** General volume moves every mode by the same amount, without changing the engine's character. */
    private static void volume() {
        for (int mode : new int[]{2, 3, 4}) {
            EngineConfig.setGeneralVolume(50);
            double normal = level(mode, 4, .7f, .7f, 50), bright = brightness(mode);
            EngineConfig.setGeneralVolume(25);
            double half = level(mode, 4, .7f, .7f, 50) / normal;
            EngineConfig.setGeneralVolume(100);
            double twice = level(mode, 4, .7f, .7f, 50) / normal, loud = brightness(mode);
            System.out.printf("mode %d: general 25 x%.2f, general 100 x%.2f, bright %.4f to %.4f%n", mode, half, twice, bright, loud);
            assert half > .45 && half < .65 && twice > 1.6 && twice < 2.1 && Math.abs(loud / bright - 1) < .45;
            EngineConfig.setGeneralVolume(0);
            assert level(mode, 4, .7f, .7f, 50) == 0;
        }
        EngineConfig.setGeneralVolume(70);
        save();
        EngineConfig.setGeneralVolume(50);
        load();
        assert EngineConfig.snapshot().generalVolume == 70;
        EngineConfig.setGeneralVolume(50);
    }

    private static void response() {
        for (int mode : new int[]{2, 3, 4}) {
            int press = halfway(step(mode, .1f, .7f, 50, 1)), lift = halfway(step(mode, .5f, 0, 50, 1.5));
            double[] cruise = step(mode, .15f, .15f, 110, 12);
            double early = 0, late = 0;
            for (int i = 0; i < 40; i++) {
                early += cruise[1 + i];
                late += cruise[cruise.length - 1 - i];
            }
            System.out.printf("mode %d: press half in %d ms, lift half in %d ms, motorway settles to %.2f, bright %.4f%n",
                    mode, press, lift, late / early, brightness(mode));
            assert press <= (mode == 2 ? 140 : 100) && lift <= 350 && late < early * .75;
        }
        assert brightness(4) > brightness(3) * 1.5 && brightness(3) > brightness(2);
        // Coasting in gear with a slightly pressed pedal: the car regenerates, so the engine must not pull.
        assert level(3, 4, .15f, -.2f, 60) < level(3, 4, .15f, .15f, 60) * .8;
        // Gear unreadable but driving.
        assert level(3, -2, .5f, .5f, 50) > 0;
    }

    private static void preview(String path) throws Exception {
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        short[] block = new short[512];
        for (int mode : new int[]{2, 3, 4}) {
            ZorstSynthEngine engine = new ZorstSynthEngine(44100);
            for (int b = 0; b < 1550; b++) {
                float t = b * 256f / 44100;
                float pedal = t < .3 ? 0 : t < 4.5 ? .65f : t < 6 ? .09f : 0;
                float speed = Math.max(0, Math.min(63, (t - .3f) * 15)) - Math.max(0, t - 6) * 8;
                SignalState.setSignal(pedal, t > 6 ? .25f : 0, speed, true, t > 8.5 ? 1 : 4,
                        mode, t > 6 ? -.25f : pedal);
                SignalState.setMasterVolume(EngineConfig.snapshot().carVolume);
                engine.render(block, 256);
                for (short v : block) { pcm.write(v); pcm.write(v >> 8); }
            }
        }
        AudioFormat format = new AudioFormat(44100, 16, 2, true, false);
        try (AudioInputStream stream = new AudioInputStream(new ByteArrayInputStream(pcm.toByteArray()),
                format, pcm.size() / 4)) {
            AudioSystem.write(stream, AudioFileFormat.Type.WAVE, new File(path));
        }
    }

    public static void main(String[] args) throws Exception {
        if (!CabinCheck.class.desiredAssertionStatus()) throw new IllegalStateException("Use -ea");
        load();
        assert !EngineConfig.launchAudio;
        save();
        load();
        double last = 0;
        for (int mode : new int[]{2, 3, 4}) {
            double loud = level(mode, 4, .7f, .7f, 50);
            EngineConfig.Snapshot s = EngineConfig.snapshot();
            assert s.cabinMix && s.profileIndex == mode - 2 && s.shiftStyle == mode - 2;
            assert s.gearMode == 6 && s.engineLayout == EngineConfig.ENGINE_TURBO_4;
            assert s.bovVolume == 0 && s.turboVolume == 16 && s.overrunStyle == 0;
            double cruise = level(mode, 4, .09f, .09f, 50);
            double acc = level(mode, 4, 0, .6f, 50);
            double regen = level(mode, 4, 0, -.6f, 50);
            System.out.printf("mode %d: cruise %.1f, acceleration %.1f, ACC %.1f, regen %.1f%n",
                    mode, cruise, loud, acc, regen);
            assert loud > last && loud > cruise * 2 && cruise > 0 && acc > regen;
            last = loud;
        }
        for (int gear : new int[]{1, 2, 3}) assert level(3, gear, .6f, .5f, 10) == 0;
        assert level(3, 4, 0, 0, 0) == 0;
        for (int power = 0; power < 3; power++) {
            assert CustomPower.profile(power + 2, "SWI69-1") == power && CustomPower.profile(power + 1, "SWI68-1") == power;
            EngineConfig.setCustomPower(power);
            double custom = level(7, 4, .7f, .7f, 50);
            assert EngineConfig.snapshot().profileIndex == power && EngineConfig.soundMode(7) == power + 2;
            double same = level(power + 2, 4, .7f, .7f, 50);
            System.out.printf("Custom with power %d: %.1f, own mode: %.1f%n", power, custom, same);
            assert Math.abs(custom / same - 1) < .08;
        }
        EngineConfig.setCustomPower(CustomPower.profile(0, "SWI69-1"));
        assert EngineConfig.soundMode(7) == 4 : "An unreadable value keeps the last setting";
        volume();
        fullThrottle();
        response();
        if (args.length > 0) preview(args[0]);
        EngineConfig.setCabinMix(false);
        EngineConfig.setCarVolume(.35f);
        save();
        load();
        assert !EngineConfig.snapshot().cabinMix && EngineConfig.snapshot().carVolume == .35f;
        values.clear();
        values.put("drive_profiles", true);
        values.put("profile_1_engine", EngineConfig.ENGINE_V6);
        values.put("profile_1_volume", 110);
        load();
        SignalState.setSignal(.2f, 0, 30, true, 4, 3, .2f);
        EngineConfig.Snapshot old = EngineConfig.snapshot();
        assert !old.cabinMix && old.engineLayout == EngineConfig.ENGINE_V6 && old.carVolume == 1.1f;
        assert EngineConfig.profile(0).engine == EngineConfig.ENGINE_FUTURISTIC_B;
        System.out.println("Cabin checks passed");
    }
}
