package com.mg4.zorst.telemetry;

import android.content.SharedPreferences;
import com.mg4.zorst.audio.ZorstSynthEngine;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;

/** Plays the app's own renderer in a desktop browser. Start it with tools/sound_preview.ps1. */
public final class SoundPreview {
    private static ZorstSynthEngine engine = new ZorstSynthEngine(44100);

    private static float number(Map<String, String> q, String key) {
        float value = Float.parseFloat(q.getOrDefault(key, "0"));
        return Float.isFinite(value) ? value : 0;
    }

    private static void send(HttpExchange x, String type, byte[] body) throws java.io.IOException {
        x.getResponseHeaders().set("Content-Type", type);
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(200, body.length);
        x.getResponseBody().write(body);
        x.close();
    }

    private static void pcm(HttpExchange x) throws java.io.IOException {
        Map<String, String> q = new HashMap<>();
        for (String pair : x.getRequestURI().getQuery().split("&")) {
            int at = pair.indexOf('=');
            q.put(pair.substring(0, at), pair.substring(at + 1));
        }
        if (q.containsKey("reset")) engine = new ZorstSynthEngine(44100);
        EngineConfig.setCustomPower((int) number(q, "custom"));
        EngineConfig.setCabinMix(!"0".equals(q.get("cabin")));
        if (q.containsKey("engine")) {
            // The app keeps one engine per drive mode. Here one choice covers all, to compare engines.
            int id = Math.max(0, Math.min(EngineConfig.ENGINE_COUNT - 1, (int) number(q, "engine")));
            for (int i = 0; i < 3; i++) {
                EngineConfig.DriveProfile p = EngineConfig.profile(i);
                p.engine = id;
                EngineConfig.setProfile(i, p);
            }
        }
        float power = number(q, "power");
        SignalState.setSignal(number(q, "pedal"), Math.max(0, -power), number(q, "speed"), true, 4,
                (int) number(q, "mode"), power);
        if (q.containsKey("general")) EngineConfig.setGeneralVolume((int) number(q, "general"));
        if (q.containsKey("volume")) EngineConfig.setCarVolume(number(q, "volume") / 20);
        EngineConfig.Snapshot s = EngineConfig.snapshot();
        SignalState.setMasterVolume(s.outputVolume);
        short[] block = new short[2048];
        engine.render(block, 1024);
        byte[] body = new byte[4096];
        for (int i = 0; i < block.length; i++) {
            body[i * 2] = (byte) block[i];
            body[i * 2 + 1] = (byte) (block[i] >> 8);
        }
        x.getResponseHeaders().set("X-State", Math.round(SignalState.getAudioRpm()) + "," + SignalState.getAudioGear()
                + "," + s.profileIndex + "," + Math.round(s.carVolume * 20) + "," + s.generalVolume + "," + s.engineLayout);
        send(x, "application/octet-stream", body);
    }

    public static void main(String[] args) throws Exception {
        Path page = Paths.get(args[0]);
        // Empty preferences are a new install, so this plays exactly the defaults a car would get.
        EngineConfig.loadPreferences((SharedPreferences) Proxy.newProxyInstance(SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (self, method, a) ->
                        method.getName().equals("getAll") ? new HashMap<String, Object>()
                                : method.getName().equals("contains") ? (Object) false : a[1]));
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 8765), 0);
        server.createContext("/", x -> send(x, "text/html; charset=utf-8", Files.readAllBytes(page)));
        server.createContext("/engines", x -> {
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < EngineConfig.ENGINE_COUNT; i++)
                names.append(i == 0 ? "" : "\n").append(EngineConfig.engineName(i));
            send(x, "text/plain; charset=utf-8", names.toString().getBytes("UTF-8"));
        });
        server.createContext("/pcm", x -> {
            try { pcm(x); }
            catch (RuntimeException bad) { x.sendResponseHeaders(400, -1); x.close(); }
        });
        server.start();
        System.out.println("http://localhost:8765");
    }
}
