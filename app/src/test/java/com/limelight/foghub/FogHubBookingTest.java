package com.limelight.foghub;

import org.json.JSONObject;
import org.junit.Test;

import java.time.Instant;
import java.time.LocalDateTime;

import static org.junit.Assert.*;

public class FogHubBookingTest {
    private static final Instant NOW = Instant.parse("2026-12-03T20:45:00Z");
    private static final LocalDateTime MIDNIGHT = LocalDateTime.parse("2026-12-04T00:00");

    @Test public void offersWholeFutureHoursAndUsesMoscowCalendarDays() {
        assertEquals(MIDNIGHT, FogHubBooking.firstStart(NOW));
        assertFalse(FogHubBooking.allowed(MIDNIGHT, 1, 0, 4, NOW));
        assertTrue(FogHubBooking.allowed(MIDNIGHT, 4, 1, 4, NOW));
        assertFalse(FogHubBooking.allowed(MIDNIGHT, 5, 1, 4, NOW));
        assertFalse(FogHubBooking.allowed(MIDNIGHT.minusHours(1), 1, 1, 4, NOW));
        assertFalse(FogHubBooking.allowed(MIDNIGHT.plusMinutes(15), 1, 1, 4, NOW));
        assertTrue(FogHubBooking.allowed(MIDNIGHT.plusHours(23), 2, 1, 4, NOW));
        assertFalse(FogHubBooking.allowed(MIDNIGHT.plusDays(1), 1, 1, 4, NOW));
    }

    @Test public void handlesAMissingEndAcrossMidnightAndAllowsOnlyOwnPlannedEdits() throws Exception {
        JSONObject row = new JSONObject("{id:500,pc_id:123,length:2,date_start:'03.12.2026 23:00:00',date_end:null,is_own:true,status:1}");
        FogHubBooking booking = FogHubBooking.read(row, 123);
        assertEquals(MIDNIGHT.plusHours(1), booking.end);
        assertTrue(booking.editable());
        assertFalse(FogHubBooking.read(row.put("is_own", false), 123).editable());
        assertFalse(FogHubBooking.read(row.put("is_own", true).put("status", 2), 123).editable());
        assertNull(FogHubBooking.read(row, 321));
        assertNull(FogHubBooking.read(row.put("date_start", "31.11.2026 21:00:00"), 123));
    }

    @Test public void sendsChosenMoscowDateAndHourWithTheCorrectIdentifier() throws Exception {
        JSONObject create = FogHubBooking.body(123, 0, MIDNIGHT, 2);
        assertEquals(123, create.getInt("pc_id"));
        assertFalse(create.has("id"));
        assertEquals("04.12.2026", create.getString("date"));
        assertEquals("00:00", create.getString("time"));
        assertEquals(2, create.getInt("length"));
        JSONObject edit = FogHubBooking.body(123, 500, MIDNIGHT.plusHours(23), 4);
        assertEquals(500, edit.getInt("id"));
        assertFalse(edit.has("pc_id"));
        assertEquals("23:00", edit.getString("time"));
    }

    @Test public void onlyAnOwnedPlannedSlotConfirmsAnInterruptedWrite() throws Exception {
        JSONObject row = new JSONObject("{id:500,pc_id:123,length:2,date_start:'04.12.2026 00:00:00',is_own:true,status:1}");
        FogHubBooking booking = FogHubBooking.read(row, 123);
        assertTrue(booking.matchesPlannedSlot(MIDNIGHT, 2));
        assertFalse(booking.matchesPlannedSlot(MIDNIGHT.plusHours(1), 2));
        assertFalse(booking.matchesPlannedSlot(MIDNIGHT, 1));
        assertFalse(FogHubBooking.read(row.put("status", 2), 123).matchesPlannedSlot(MIDNIGHT, 2));
        assertFalse(FogHubBooking.read(row.put("status", 1).put("is_own", false), 123).matchesPlannedSlot(MIDNIGHT, 2));
    }
}
