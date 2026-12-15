package com.limelight.foghub;

import android.os.Build;
import android.os.SystemClock;

import com.limelight.BuildConfig;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import io.sentry.SentryClient;
import io.sentry.SentryEvent;
import io.sentry.SentryLevel;
import io.sentry.SentryOptions;
import io.sentry.protocol.Message;

final class ReportSink {
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), new ThreadPoolExecutor.DiscardPolicy());
    private static final LinkedHashMap<String, Long> recent = new LinkedHashMap<>();
    private static SentryClient client;

    static void send(String stage, int code, String reason, boolean warning) {
        if (BuildConfig.REPORT_DSN.isEmpty()) return;
        try {
            worker.execute(() -> {
                try {
                    SentryEvent event = event(stage, code, reason, warning, Build.VERSION.RELEASE,
                            Build.MANUFACTURER, Build.MODEL);
                    if (!allow(event.getMessage().getFormatted(), SystemClock.elapsedRealtime())) return;
                    if (client == null) client = new SentryClient(options(BuildConfig.REPORT_DSN));
                    client.captureEvent(event);
                } catch (RuntimeException | LinkageError ignored) {
                    // A failed report must never disrupt playback or trigger another report.
                }
            });
        } catch (RuntimeException ignored) {
            // Best effort only.
        }
    }

    static boolean allow(String key, long now) {
        Long previous = recent.get(key);
        if (previous != null && now - previous < 60_000) return false;
        recent.remove(key);
        if (recent.size() >= 32) recent.remove(recent.keySet().iterator().next());
        recent.put(key, now);
        return true;
    }

    static SentryOptions options(String dsn) {
        // Standalone client, no global integrations, crash handler or automatic enrichment.
        SentryOptions options = new SentryOptions();
        options.setDsn(dsn);
        options.getEventProcessors().clear();
        options.setAttachServerName(false);
        options.setAttachStacktrace(false);
        options.setSendClientReports(false);
        options.setMaxQueueSize(8);
        return options;
    }

    static SentryEvent event(String stage, int code, String reason, boolean warning,
                             String android, String manufacturer, String model) {
        SentryEvent event = new SentryEvent();
        Message message = new Message();
        message.setFormatted("FogHub Android / " + stage + " / " + reason + " (" + code + ")");
        event.setMessage(message);
        event.setFingerprints(Arrays.asList("android", stage, reason, Integer.toString(code)));
        event.setLevel(warning ? SentryLevel.WARNING : SentryLevel.ERROR);
        event.setEnvironment("prod");
        event.setPlatform("java");
        event.setRelease(BuildConfig.APPLICATION_ID + "@" + BuildConfig.VERSION_NAME + "+" + BuildConfig.VERSION_CODE);
        event.setTag("app", "android");
        event.setTag("stage", stage);
        event.setTag("reason", reason);
        event.setTag("code", Integer.toString(code));
        event.setTag("android", android);
        event.setTag("manufacturer", manufacturer);
        event.setTag("model", model);
        return event;
    }
}
