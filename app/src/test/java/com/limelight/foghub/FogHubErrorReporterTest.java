package com.limelight.foghub;

import org.junit.Test;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.net.SocketTimeoutException;

import static org.junit.Assert.*;

public class FogHubErrorReporterTest {
    @Test public void recoveryAndCancellationDoNotReport() {
        IOException error = new java.net.SocketException("Connection reset");
        assertFalse(FogHubErrorReporter.reportable(new FogHubConnection.ActiveRental(1, error)));
        assertFalse(FogHubErrorReporter.reportable(new FogHubConnection.RestorePending(error)));
        assertFalse(FogHubErrorReporter.reportable(new FogHubConnection.SessionUncertain(error)));
        assertFalse(FogHubErrorReporter.reportable(new java.io.InterruptedIOException()));
        assertTrue(FogHubErrorReporter.reportable(new SocketTimeoutException()));
        assertTrue(FogHubErrorReporter.reportable(error));
    }

    @Test public void afterStartupEvenAnUnexpectedDisconnectHasNoDiagnostic() {
        var startup = new FogHubErrorReporter.Startup();
        IOException original = new IOException();
        assertSame(original, startup.diagnostic(original));
        startup.started();
        assertNull(startup.diagnostic(null));
        assertNull(startup.diagnostic(original));
    }

    @Test public void socketReasonsAreFixedLabels() {
        assertEquals("connection refused", FogHubErrorReporter.reason(new java.net.ConnectException("ECONNREFUSED 192.0.2.1")));
        assertEquals("network unreachable", FogHubErrorReporter.reason(new java.net.SocketException("ENETUNREACH")));
        assertEquals("socket closed", FogHubErrorReporter.reason(new java.net.SocketException("Socket closed")));
        assertEquals("socket", FogHubErrorReporter.reason(new java.net.SocketException("private")));
    }

    @Test public void hostReasonsUseOnlyTheNumericStatus() {
        assertEquals("application minimized", FogHubErrorReporter.reason(
                new com.limelight.nvstream.http.HostHttpResponseException(525, "private host")));
        assertFalse(FogHubErrorReporter.reportable(new InterruptedException()));
    }

    @Test public void zeroCodeFailuresRetainDifferentReasonsWithoutPrivateText() {
        assertEquals("timeout", FogHubErrorReporter.reason(new IOException(
                new SocketTimeoutException("private host"))));
        assertEquals("invalid xml", FogHubErrorReporter.reason(new XmlPullParserException("private xml")));
        assertEquals("io", FogHubErrorReporter.reason(new IOException("secret")));
        assertEquals("unknown", FogHubErrorReporter.reason(null));
    }

    @Test public void onlyKnownStagesAreReported() {
        assertEquals("application launch", FogHubErrorReporter.safeStage("Private application"));
        assertEquals("RTSP handshake", FogHubErrorReporter.safeStage("RTSP handshake"));
    }
}
