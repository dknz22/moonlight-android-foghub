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
                client.captureEvent(ReportSink.event("application launch", 0, "timeout", false, "11", "Vendor", "Model"));
                RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
                assertNotNull(request);
                byte[] body = request.getBody().toByteArray();
                if ("gzip".equals(request.getHeaders().get("Content-Encoding"))) {
                    body = new GZIPInputStream(new ByteArrayInputStream(body)).readAllBytes();
                }
                String payload = new String(body, StandardCharsets.UTF_8);
                for (String expected : new String[]{"application launch", "timeout", "prod", "android", "error", "Model", "ru.foghub.moonlight"}) {
                    assertTrue(expected, payload.contains(expected));
                }
                for (String key : new String[]{"user", "server_name", "request", "breadcrumbs", "threads", "stacktrace"}) {
                    assertFalse(key, payload.contains("\"" + key + "\":"));
                }
            } finally {
                client.close();
            }
        }
    }

    @Test public void warningsAndDuplicateWindow() {
        assertEquals(SentryLevel.WARNING, ReportSink.event("restore", 0, "io", true, "9", "Vendor", "Model").getLevel());
        assertTrue(ReportSink.allow("a", 0));
        assertFalse(ReportSink.allow("a", 59999));
        assertTrue(ReportSink.allow("b", 59999));
        assertTrue(ReportSink.allow("a", 60000));
    }
}
