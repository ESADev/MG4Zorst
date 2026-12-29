package com.mg4.zorst.telemetry;

import android.content.SharedPreferences;
import com.mg4.zorst.audio.ZorstSynthEngine;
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
        SignalState.setMasterVolume(EngineConfig.snapshot().carVolume);
        ZorstSynthEngine synth = new ZorstSynthEngine(44100);
        short[] block = new short[512];
        double sum = 0;
        for (int b = 0; b < 220; b++) {
            synth.render(block, 256);
            if (b >= 120) for (short v : block) sum += (double)v * v;
        }
        return Math.sqrt(sum / 51200);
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
