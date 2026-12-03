package com.limelight.foghub;

import org.junit.Test;

import java.time.LocalDate;
import java.util.Locale;
import java.util.TimeZone;

import static org.junit.Assert.*;

public class FogHubOperationDateTest {
    @Test public void apiTimestampsOnOneDayShareAHeadingButKeepTheirOwnSeconds() {
        FogHubOperationDate first = FogHubOperationDate.read("02.12.2026 23:55:03");
        FogHubOperationDate second = FogHubOperationDate.read("02.12.2026 19:55:03");
        FogHubOperationDate next = FogHubOperationDate.read("01.12.2026 00:55:50");
        assertEquals(LocalDate.of(2026, 12, 2), first.day);
        assertEquals(first.day, second.day);
        assertEquals("23:55:03", first.time);
        assertEquals("19:55:03", second.time);
        assertEquals(LocalDate.of(2026, 12, 1), next.day);
    }

    @Test public void isoTimestampsAndDatesWithoutTimesRetainTheirRecordedDay() {
        FogHubOperationDate iso = FogHubOperationDate.read("2026-12-02T00:15:00+03:00");
        assertEquals(LocalDate.of(2026, 12, 2), iso.day);
        assertEquals("00:15:00+03:00", iso.time);
        FogHubOperationDate shortDate = FogHubOperationDate.read("02.12.2026");
        assertEquals(iso.day, shortDate.day);
        assertEquals("", shortDate.time);
    }

    @Test public void unrecognizedOrImpossibleTimestampsRemainReadableVerbatim() {
        for (String raw : new String[]{"yesterday at noon", "31.02.2026 01:05:08", "02.12.2026 25:71:48"}) {
            FogHubOperationDate stamp = FogHubOperationDate.read(raw);
            assertNull(stamp.day);
            assertEquals(raw, stamp.time);
        }
    }

    @Test public void dayHeadingsUseTheMonthInContextAndKeepTheRecordedDayWestOfUtc() {
        TimeZone previousZone = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
            FogHubOperationDate stamp = FogHubOperationDate.read("02.12.2026 00:01:00");
            String russian = stamp.heading(FogHubOperationDate.headingFormat(Locale.forLanguageTag("ru")));
            assertTrue(russian, russian.startsWith("2 декабря 2026"));
            assertEquals("December 2, 2026", stamp.heading(FogHubOperationDate.headingFormat(Locale.US)));
        } finally {
            TimeZone.setDefault(previousZone);
        }
    }
}
