package com.limelight.foghub;

import com.limelight.nvstream.http.HostHttpResponseException;

import org.xmlpull.v1.XmlPullParserException;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;

// Only fixed labels and numeric codes cross the reporting boundary.
public final class FogHubErrorReporter {
    private FogHubErrorReporter() {}

    public static void stageFailed(String stage, int code, Throwable failure) {
        ReportSink.send(safeStage(stage), code, reason(failure), false);
    }

    public static void streamEnded(int code) {
        if (code != 0) ReportSink.send("stream terminated", code, "stream", false);
    }

    static void connectionFailed(String stage, Throwable error) {
        boolean warning = error instanceof FogHubConnection.RestorePending ||
                error instanceof FogHubConnection.PinHostNotReady ||
                error instanceof FogHubConnection.ActiveRental;
        int code = 0;
        Throwable cause = error;
        for (int i = 0; cause != null && i < 10; i++, cause = cause.getCause()) {
            if (cause instanceof InterruptedIOException && !(cause instanceof SocketTimeoutException)) return;
            if (cause instanceof FogHubApi.ApiException api) {
                if (api.status < 500 && api.status != 408 && api.status != 429) return;
                code = api.status;
                break;
            }
            if (cause instanceof HostHttpResponseException host) {
                code = host.getErrorCode();
                break;
            }
        }
        ReportSink.send(stage, code, reason(error), warning);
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
            if (failure instanceof ConnectException) return "connect failed";
            if (failure instanceof SSLPeerUnverifiedException) return "tls peer verification";
            if (failure instanceof SSLHandshakeException) return "tls handshake";
            if (failure instanceof SSLException) return "tls";
            if (failure instanceof SocketException) return "socket";
            if (failure instanceof EOFException) return "unexpected eof";
            if (failure instanceof XmlPullParserException) return "invalid xml";
            if (failure instanceof HostHttpResponseException) return "host response";
            if (failure instanceof FogHubApi.ApiException) return "api response";
            if (failure instanceof IOException) fallback = "io";
        }
        return fallback;
    }
}
