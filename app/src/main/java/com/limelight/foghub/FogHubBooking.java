package com.limelight.foghub;

import org.json.JSONObject;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class FogHubBooking {
    static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");
    static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT);
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm:ss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);

    final long id;
    final LocalDateTime start, end;
    final int length, status;
    final boolean own;
    final String statusText;

    private FogHubBooking(JSONObject row, LocalDateTime start, LocalDateTime end) {
        this.id = row.optLong("id");
        this.start = start;
        this.end = end;
        this.length = row.optInt("length");
        this.status = row.optInt("status");
        this.own = row.optBoolean("is_own");
        this.statusText = row.isNull("status_text") ? "" : row.optString("status_text");
    }

    static FogHubBooking read(JSONObject row, int pcId) {
        if (row == null || row.optLong("pc_id") != pcId || row.optLong("id") <= 0 || row.optInt("length") <= 0) {
            return null;
        }
        try {
            LocalDateTime start = LocalDateTime.parse(row.optString("date_start"), TIMESTAMP);
            LocalDateTime end = row.isNull("date_end") ? start.plusHours(row.optInt("length"))
                    : LocalDateTime.parse(row.optString("date_end"), TIMESTAMP);
            return end.isAfter(start) ? new FogHubBooking(row, start, end) : null;
        } catch (DateTimeException invalid) {
            return null;
        }
    }

    boolean editable() {
        return own && status == 1;
    }

    boolean matchesPlannedSlot(LocalDateTime requested, int requestedLength) {
        return editable() && start.equals(requested) && length == requestedLength;
    }

    static LocalDateTime firstStart(Instant now) {
        return LocalDateTime.ofInstant(now, MOSCOW).truncatedTo(ChronoUnit.HOURS).plusHours(1);
    }

    static boolean allowed(LocalDateTime start, int length, int days, int maxLength, Instant now) {
        LocalDate today = LocalDateTime.ofInstant(now, MOSCOW).toLocalDate();
        return start != null && length > 0 && length <= maxLength
                && start.toLocalTime().equals(start.toLocalTime().truncatedTo(ChronoUnit.HOURS))
                && !start.isBefore(firstStart(now)) && !start.toLocalDate().isAfter(today.plusDays(days));
    }

    static JSONObject body(int pcId, long bookingId, LocalDateTime start, int length) {
        Map<String, Object> values = new HashMap<>();
        if (bookingId == 0) values.put("pc_id", pcId);
        else values.put("id", bookingId);
        values.put("date", DATE.format(start));
        values.put("time", HOUR.format(start));
        values.put("length", length);
        return new JSONObject(values);
    }
}
