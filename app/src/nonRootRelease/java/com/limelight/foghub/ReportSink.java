package com.limelight.foghub;

import android.os.Build;
import android.os.SystemClock;

import com.limelight.BuildConfig;
import com.limelight.nvstream.NvConnection;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;
import java.util.LinkedHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import io.sentry.SentryClient;
import io.sentry.SentryEvent;
import io.sentry.SentryLevel;
import io.sentry.SentryOptions;
import io.sentry.protocol.Message;
import io.sentry.protocol.SentryException;
import io.sentry.protocol.SentryStackFrame;
import io.sentry.protocol.SentryStackTrace;

final class ReportSink {
    private static final ThreadPoolExecutor worker = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), new ThreadPoolExecutor.DiscardPolicy());
    private static final LinkedHashMap<String, Long> recent = new LinkedHashMap<>();
    private static SentryClient client;

    static void send(String stage, int code, String reason, Throwable diagnostic) {
        if (BuildConfig.REPORT_DSN.isEmpty()) return;
        try {
            worker.execute(() -> {
                try {
                    SentryEvent event = event(stage, code, reason, diagnostic, Build.VERSION.SDK_INT);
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

    private static final Pattern MODULE = Pattern.compile(
            "(?:com\\.limelight|java|javax|android|libcore|okhttp3|okio|org\\.xmlpull)\\.[A-Za-z0-9_$.]{1,180}");
    private static final Pattern METHOD = Pattern.compile("[A-Za-z0-9_$]{1,128}|<init>|<clinit>");

    // Build protocol frames explicitly. The SDK never receives the original throwable,
    // exception messages, filenames, local variables, or suppressed exceptions.
    private static SentryException exception(Throwable diagnostic, String summary) {
        List<SentryStackFrame> frames = new ArrayList<>();
        Throwable source = diagnostic;
        for (int i = 0; i < 9 && source.getCause() != null; i++) source = source.getCause();
        for (StackTraceElement element : source.getStackTrace()) {
            String module = element.getClassName();
            if (!MODULE.matcher(module).matches() || !METHOD.matcher(element.getMethodName()).matches()
                    || module.startsWith(FogHubErrorReporter.class.getName())) continue;
            SentryStackFrame frame = new SentryStackFrame();
            frame.setModule(module);
            frame.setFunction(element.getMethodName());
            if (element.getLineNumber() > 0) frame.setLineno(element.getLineNumber());
            frame.setInApp(module.startsWith("com.limelight."));
            frames.add(frame);
            if (frames.size() == 48) break;
        }
        Collections.reverse(frames);
        SentryException exception = new SentryException();
        String type = source.getClass().getName();
        exception.setType(diagnostic instanceof FogHubErrorReporter.CallbackTrace ? "MoonlightStartupCallback"
                : MODULE.matcher(type).matches() ? type : "FogHubConnectionFailure");
        exception.setValue(summary);
        if (!frames.isEmpty()) exception.setStacktrace(new SentryStackTrace(frames));
        return exception;
    }

    static SentryEvent event(String stage, int code, String reason, Throwable diagnostic, int api) {
        SentryEvent event = new SentryEvent();
        Message message = new Message();
        message.setFormatted("FogHub Android / " + stage + " / " + reason + (code == 0 ? "" : " (" + code + ")"));
        event.setMessage(message);
        event.setExceptions(Collections.singletonList(exception(diagnostic, message.getFormatted())));
        event.setTag("trace_source", diagnostic instanceof FogHubErrorReporter.CallbackTrace ? "callback"
                : diagnostic instanceof NvConnection.LaunchDiagnostic ? "launch_check" : "exception");
        event.setFingerprints(Arrays.asList("android", stage, reason, Integer.toString(code)));
        event.setLevel(SentryLevel.ERROR);
        event.setEnvironment("prod");
        event.setPlatform("java");
        event.setRelease(BuildConfig.APPLICATION_ID + "@" + BuildConfig.VERSION_NAME + "+" + BuildConfig.VERSION_CODE);
        event.setTag("app", "android");
        event.setTag("stage", stage);
        event.setTag("reason", reason);
        event.setTag("code", Integer.toString(code));
        event.setTag("android_api", Integer.toString(api));
        return event;
    }
}
