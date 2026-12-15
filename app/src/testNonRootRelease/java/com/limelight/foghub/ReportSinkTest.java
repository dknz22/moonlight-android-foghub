package com.limelight.foghub;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import io.sentry.SentryClient;
import io.sentry.SentryLevel;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import static org.junit.Assert.*;

public class ReportSinkTest {
    @Test public void sendsOnlyExplicitDataToLocalReceiver() throws Exception {
        try (MockWebServer server = new MockWebServer()) {
            server.start(InetAddress.getByName("127.0.0.1"), 0);
            server.enqueue(new MockResponse.Builder().body("{}").build());
            SentryClient client = new SentryClient(ReportSink.options("http://test@127.0.0.1:" + server.getPort() + "/1"));
            try {
                java.net.SocketException cause = new java.net.SocketException("ECONNRESET 192.0.2.1 token=secret");
                cause.setStackTrace(new StackTraceElement[]{
                        new StackTraceElement("java.net.Socket", "read", "/home/private/Socket.java", 32),
                        new StackTraceElement("com.limelight.Game", "stageFailed", "private", 50),
                        new StackTraceElement("com.limelight.Game", "private@domain.com", "private", 10),
                        new StackTraceElement("private.host", "read", "private", 10)});
                Throwable failure = new java.io.IOException("private", cause);
                client.captureEvent(ReportSink.event("application launch", 0, FogHubErrorReporter.reason(failure), failure, 30));
                RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
                assertNotNull(request);
                byte[] body = request.getBody().toByteArray();
                if ("gzip".equals(request.getHeaders().get("Content-Encoding"))) {
                    body = new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes();
                }
                String payload = new String(body, StandardCharsets.UTF_8);
                for (String expected : new String[]{"application launch", "connection reset", "prod", "android_api",
                        "error", "ru.foghub.moonlight", "stacktrace", "java.net.SocketException", "stageFailed", "lineno"}) {
                    assertTrue(expected, payload.contains(expected));
                }
                assertTrue(payload.indexOf("stageFailed") < payload.indexOf("\"read\""));
                for (String forbidden : new String[]{"private", "secret", "192.0.2.1", "ECONNRESET", "manufacturer", "model"}) {
                    assertFalse(forbidden, payload.contains(forbidden));
                }
                for (String key : new String[]{"user", "server_name", "request", "breadcrumbs", "threads", "filename", "vars"}) {
                    assertFalse(key, payload.contains("\"" + key + "\":"));
                }
            } finally {
                client.close();
            }
        }
    }

    @Test public void callbackTraceIsDistinctFromAnException() {
        var event = ReportSink.event("RTSP handshake", -1, "stage failed",
                new FogHubErrorReporter.Startup().diagnostic(null), 28);
        assertEquals(SentryLevel.ERROR, event.getLevel());
        assertEquals("callback", event.getTag("trace_source"));
        assertEquals("MoonlightStartupCallback", event.getExceptions().get(0).getType());
        assertNotNull(event.getExceptions().get(0).getStacktrace());
    }

    @Test public void duplicateWindow() {
        assertTrue(ReportSink.allow("a", 0));
        assertFalse(ReportSink.allow("a", 59999));
        assertTrue(ReportSink.allow("b", 59999));
        assertTrue(ReportSink.allow("a", 60000));
    }
}
