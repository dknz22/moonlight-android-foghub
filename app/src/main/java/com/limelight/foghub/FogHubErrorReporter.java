package com.limelight.foghub;

import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.http.HostHttpResponseException;
import com.limelight.nvstream.jni.MoonBridge;

import org.xmlpull.v1.XmlPullParserException;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.Locale;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

public final class FogHubErrorReporter {
    private FogHubErrorReporter() {}

    // Per Game instance. Unlike Game.connected, this stays true during teardown.
    public static final class Startup {
        private volatile boolean connected;

        public void started() {
            connected = true;
        }

        public Throwable diagnostic(Throwable original) {
            if (connected) return null;
            // Capture the callback thread before the switch to the UI thread.
            return original != null ? original : new CallbackTrace();
        }

        public void failed(String stage, int code, Throwable diagnostic) {
            if (connected || !reportable(diagnostic)) return;
            if (diagnostic instanceof HostHttpResponseException host) code = host.getErrorCode();
            ReportSink.send(safeStage(stage), code, reason(diagnostic), diagnostic);
        }

        public void terminated(int code, Throwable diagnostic) {
            if (connected || diagnostic == null || code == MoonBridge.ML_ERROR_GRACEFUL_TERMINATION) return;
            String reason = switch (code) {
                case MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC -> "no video traffic";
                case MoonBridge.ML_ERROR_NO_VIDEO_FRAME -> "no video frame";
                case MoonBridge.ML_ERROR_PROTECTED_CONTENT -> "protected content";
                case MoonBridge.ML_ERROR_FRAME_CONVERSION -> "frame conversion failed";
                default -> "terminated before startup";
            };
            ReportSink.send("stream startup", code, reason, diagnostic);
        }
    }

    static final class CallbackTrace extends Throwable {}

    static boolean reportable(Throwable error) {
        Throwable cause = error;
        for (int i = 0; cause != null && i < 10; i++, cause = cause.getCause()) {
            if (cause instanceof FogHubConnection.RestorePending || cause instanceof FogHubConnection.ActiveRental ||
                    cause instanceof FogHubConnection.SessionUncertain || cause instanceof InterruptedException ||
                    cause instanceof InterruptedIOException && !(cause instanceof SocketTimeoutException)) return false;
            if (cause instanceof FogHubApi.ApiException api && api.status < 500 &&
                    api.status != 408 && api.status != 429) return false;
        }
        return error != null;
    }

    static void connectionFailed(String stage, Throwable error) {
        if (!reportable(error)) return;
        int code = 0;
        Throwable cause = error;
        for (int i = 0; cause != null && i < 10; i++, cause = cause.getCause()) {
            if (cause instanceof FogHubApi.ApiException api) code = api.status;
            if (cause instanceof HostHttpResponseException host) code = host.getErrorCode();
        }
        ReportSink.send(stage, code, reason(error), error);
    }

    // Moonlight also passes arbitrary host application names as stages.
    static String safeStage(String stage) {
        return switch (stage == null ? "" : stage) {
            case "platform initialization", "name resolution", "RTSP handshake",
                 "audio stream initialization", "control stream initialization",
                 "video stream initialization", "input stream initialization",
                 "control stream establishment", "video stream establishment",
                 "audio stream establishment", "input stream establishment" -> stage;
            default -> "application launch";
        };
    }

    static String reason(Throwable failure) {
        String fallback = "unknown";
        for (int i = 0; failure != null && i < 10; i++, failure = failure.getCause()) {
            if (failure instanceof SocketTimeoutException) return "timeout";
            if (failure instanceof UnknownHostException) return "dns";
            if (failure instanceof NoRouteToHostException) return "no route";
            if (failure instanceof SocketException socket) {
                // Match locally. Never copy the message, which can include a host address.
                String text = String.valueOf(socket.getMessage()).toLowerCase(Locale.ROOT);
                if (text.contains("econnrefused") || text.contains("connection refused")) return "connection refused";
                if (text.contains("econnreset") || text.contains("connection reset")) return "connection reset";
                if (text.contains("enetunreach") || text.contains("network is unreachable")) return "network unreachable";
                if (text.contains("ehostunreach") || text.contains("no route to host")) return "host unreachable";
                if (text.contains("etimedout") || text.contains("timed out")) return "timeout";
                if (text.contains("epipe") || text.contains("broken pipe")) return "broken pipe";
                if (text.contains("socket closed") || text.contains("socket is closed")) return "socket closed";
                fallback = socket instanceof ConnectException ? "connect failed" : "socket";
                continue;
            }
            if (failure instanceof SSLPeerUnverifiedException) return "tls peer verification";
            if (failure instanceof SSLHandshakeException) return "tls handshake";
            if (failure instanceof SSLException) return "tls";
            if (failure instanceof EOFException) return "unexpected eof";
            if (failure instanceof XmlPullParserException) return "invalid xml";
            if (failure instanceof NvConnection.LaunchDiagnostic check) return check.reason;
            if (failure instanceof HostHttpResponseException host) {
                return switch (host.getErrorCode()) {
                    case 401 -> "host access denied";
                    case 470 -> "cannot resume another device session";
                    case 525 -> "application minimized";
                    case 599 -> "cannot end another device session";
                    default -> "host response";
                };
            }
            if (failure instanceof FogHubApi.ApiException) return "api response";
            if (failure instanceof CallbackTrace) return "stage failed";
            if (failure instanceof IOException && fallback.equals("unknown")) fallback = "io";
        }
        return fallback;
    }
}
