package com.limelight.foghub;

import org.junit.Test;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.net.SocketTimeoutException;

import static org.junit.Assert.assertEquals;

public class FogHubErrorReporterTest {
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
