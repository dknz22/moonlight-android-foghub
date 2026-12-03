package com.limelight.foghub;

import java.text.DateFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

final class FogHubOperationDate {
    private static final DateTimeFormatter API_DAY = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    final LocalDate day;
    final String time;

    private FogHubOperationDate(LocalDate day, String time) {
        this.day = day;
        this.time = time;
    }

    static DateFormat headingFormat(Locale locale) {
        // Android's date formatter uses the contextual month form (e.g. «2 декабря»).
        DateFormat format = DateFormat.getDateInstance(DateFormat.LONG, locale);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format;
    }

    String heading(DateFormat format) {
        return format.format(new Date(TimeUnit.DAYS.toMillis(day.toEpochDay())));
    }

    static FogHubOperationDate read(String timestamp) {
        int separator = timestamp.indexOf(' ');
        if (separator < 0) separator = timestamp.indexOf('T');
        String date = separator < 0 ? timestamp : timestamp.substring(0, separator);
        String time = separator < 0 ? "" : timestamp.substring(separator + 1);
        try {
            LocalDate day = LocalDate.parse(date, date.contains(".") ? API_DAY : DateTimeFormatter.ISO_LOCAL_DATE);
            if (separator >= 0) DateTimeFormatter.ISO_TIME.parse(time);
            return new FogHubOperationDate(day, time);
        } catch (DateTimeParseException unrecognized) {
            return new FogHubOperationDate(null, timestamp);
        }
    }
}
