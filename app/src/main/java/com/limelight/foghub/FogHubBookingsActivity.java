package com.limelight.foghub;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.foghub.FogHubApi.ApiException;
import com.limelight.foghub.FogHubApi.Endpoint;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

public final class FogHubBookingsActivity extends FogHubScreenActivity {
    private static final String PC = "foghub.booking.pc", NAME = "foghub.booking.name";
    private static final long SCHEDULE = -1;
    private int pcId, pageNumber = 1, pageCount, length = 1, originalLength;
    private String pcName, notice;
    private JSONObject rules;
    private boolean canCreate, reconciling;
    private List<FogHubBooking> bookings;
    private int anchorPage, scrollOffset;
    private long focusedBooking = SCHEDULE;
    // 0 is a new booking. Positive IDs come from an owned, planned row.
    private long editorId = SCHEDULE, pendingId;
    private LocalDateTime start, originalStart;
    private Endpoint pendingWrite;

    static Intent forPc(Context context, int pcId, String name) {
        return new Intent(context, FogHubBookingsActivity.class).putExtra(PC, pcId).putExtra(NAME, name);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        pcId = getIntent().getIntExtra(PC, 0);
        if (pcId <= 0) {
            finish();
            return;
        }
        pcName = getIntent().getStringExtra(NAME);
        if (pcName == null || pcName.isEmpty()) pcName = getString(R.string.foghub_pc_number, pcId);
        if (state != null) {
            pageNumber = state.getInt("page", 1);
            anchorPage = state.getInt("anchorPage");
            scrollOffset = state.getInt("offset");
            focusedBooking = state.getLong("focusedBooking", SCHEDULE);
            editorId = state.getLong("editor", SCHEDULE);
            if (state.containsKey("start")) start = LocalDateTime.parse(state.getString("start"));
            length = state.getInt("length", 1);
            if (state.containsKey("original")) originalStart = LocalDateTime.parse(state.getString("original"));
            originalLength = state.getInt("originalLength");
            if (state.containsKey("write")) pendingWrite = Endpoint.valueOf(state.getString("write"));
            pendingId = state.getLong("target");
        }
        setTitle(R.string.foghub_schedule);
    }

    @Override void reload() {
        rememberPosition();
        // A stopped activity may have missed the reply after the server committed a mutation.
        if (pendingWrite != null) {
            reconciling = true;
            editorId = SCHEDULE;
            page(R.string.foghub_schedule);
            heading();
            note(getString(R.string.foghub_booking_checking));
        }
        request(Endpoint.PC_BOOKING_INFO, Collections.singletonMap("id", String.valueOf(pcId)), null, data -> {
            JSONObject pc = data.optJSONObject("pc");
            if (pc == null || pc.optLong("id") != pcId) {
                readError(getString(R.string.foghub_invalid_response));
                return;
            }
            String name = FogHubDisplay.text(pc, "name");
            if (!name.isEmpty()) pcName = name;
            rules = pc.optJSONObject("booking");
            if (rules == null || !rules.optBoolean("enabled")) {
                editorId = SCHEDULE;
                page(R.string.foghub_schedule);
                heading();
                note(getString(R.string.foghub_booking_disabled));
                return;
            }
            canCreate = data.optBoolean("can_book") && rules.optBoolean("can_book");
            if (pendingWrite != null) reconcile();
            else if (editorId > 0) verify(editorId, originalStart, originalLength, () -> editor(R.id.foghub_booking_date));
            else if (editorId == 0 && canCreate) editor(R.id.foghub_booking_date);
            else {
                editorId = SCHEDULE;
                readPage(pageNumber, this::schedule);
            }
        }, error -> readError(errorText(error)));
    }

    @Override void unauthorized(Endpoint attempted) {
        if (pendingWrite == attempted) pendingWrite = null;
    }

    private void readPage(int number, Runnable done) {
        Map<String, String> query = new HashMap<>();
        query.put("id", String.valueOf(pcId));
        query.put("page", String.valueOf(number));
        request(Endpoint.BOOKINGS, query, null, data -> {
            JSONObject meta = data.optJSONObject("_meta");
            JSONArray items = data.optJSONArray("items");
            int last = meta.optInt("pageCount");
            int current = meta.optInt("currentPage");
            int expected = Math.min(number, Math.max(1, last));
            if (current != expected) {
                if (number > expected) readPage(expected, done);
                else readError(getString(R.string.foghub_invalid_response));
                return;
            }
            List<FogHubBooking> rows = new ArrayList<>(items.length());
            for (int i = 0; i < items.length(); i++) {
                FogHubBooking booking = FogHubBooking.read(items.optJSONObject(i), pcId);
                if (booking == null) {
                    readError(getString(R.string.foghub_invalid_response));
                    return;
                }
                rows.add(booking);
            }
            bookings = rows;
            pageCount = last;
            pageNumber = current;
            done.run();
        }, error -> readError(errorText(error)));
    }

    private void findBooking(int page, Predicate<FogHubBooking> matches, Consumer<FogHubBooking> done) {
        readPage(page, () -> {
            for (FogHubBooking booking : bookings) {
                if (matches.test(booking)) {
                    done.accept(booking);
                    return;
                }
            }
            if (pageNumber < pageCount) findBooking(pageNumber + 1, matches, done);
            else done.accept(null);
        });
    }

    private void verify(long id, LocalDateTime expectedStart, int expectedLength, Runnable verified) {
        findBooking(1, booking -> booking.id == id, found -> {
            if (found != null && found.matchesPlannedSlot(expectedStart, expectedLength)) verified.run();
            else {
                editorId = SCHEDULE;
                notice = getString(R.string.foghub_booking_changed);
                schedule();
            }
        });
    }

    private void reconcile() {
        findBooking(1, booking -> pendingWrite == Endpoint.CREATE_BOOKING
                ? booking.matchesPlannedSlot(start, length) : booking.id == pendingId, found -> {
            int result = R.string.foghub_booking_unconfirmed;
            if (pendingWrite == Endpoint.DELETE_BOOKING && found == null) result = R.string.foghub_booking_gone;
            if (pendingWrite != Endpoint.DELETE_BOOKING && found != null && found.matchesPlannedSlot(start, length)) {
                result = R.string.foghub_booking_found;
            }
            notice = getString(result);
            pendingWrite = null;
            schedule();
        });
    }

    private void readError(String error) {
        page(R.string.foghub_schedule);
        heading();
        message(error);
        button(getString(R.string.foghub_retry), this::reload);
    }

    private void heading() {
        note(pcName).setTextSize(20);
        note(getString(R.string.foghub_booking_timezone));
    }

    private String day(LocalDate date) {
        return DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(getResources().getConfiguration().locale).format(date);
    }

    private String interval(FogHubBooking booking) {
        String endDay = booking.end.toLocalDate().equals(booking.start.toLocalDate())
                ? "" : day(booking.end.toLocalDate()) + " ";
        return FogHubBooking.HOUR.format(booking.start) + " – " + endDay + FogHubBooking.HOUR.format(booking.end);
    }

    private void rememberPosition() {
        if (fields.findViewById(R.id.foghub_booking_slot) == null) return;
        anchorPage = pageNumber;
        scrollOffset = scroll.getScrollY();
        View focus = getCurrentFocus();
        focusedBooking = focus != null && focus.getTag() instanceof Long id ? id : SCHEDULE;
    }

    private void schedule() {
        page(R.string.foghub_schedule);
        heading();
        if (bookings.isEmpty()) note(getString(R.string.foghub_booking_empty));
        LocalDate previous = null;
        for (FogHubBooking booking : bookings) {
            LocalDate date = booking.start.toLocalDate();
            if (!date.equals(previous)) {
                TextView group = note(day(date));
                group.setTextSize(18);
                group.setPadding(0, dp(12), 0, dp(4));
            }
            previous = date;
            String range = interval(booking);
            TextView time = note(range);
            time.setId(R.id.foghub_booking_slot);
            time.setTag(booking.id);
            time.setTextSize(17);
            time.setMinHeight(dp(48));
            time.setGravity(android.view.Gravity.CENTER_VERTICAL);
            time.setFocusable(true);
            time.setBackgroundResource(R.drawable.foghub_navigation_item);
            String owner = getString(booking.own ? R.string.foghub_booking_own : R.string.foghub_booking_occupied);
            TextView subtitle = note(booking.own && booking.status != 1
                    ? FogHubDisplay.details(owner, booking.statusText) : owner);
            time.setContentDescription(day(date) + ", " + range + ", " + subtitle.getText());
            if (booking.own) subtitle.setTextColor(FogHubDisplay.accent(this));
            if (booking.editable()) {
                View actions = getLayoutInflater().inflate(R.layout.foghub_booking_actions, fields, false);
                View edit = actions.findViewById(R.id.foghub_booking_edit);
                View cancel = actions.findViewById(R.id.foghub_booking_cancel);
                edit.setTag(booking.id);
                cancel.setTag(booking.id);
                edit.setOnClickListener(v -> begin(booking));
                cancel.setOnClickListener(v -> confirmCancel(booking));
                fields.addView(actions);
            }
        }
        pagination(pageNumber, pageCount, next -> readPage(next, this::schedule));
        if (canCreate) {
            Button create = primary(getString(R.string.foghub_booking_create), () -> begin(null));
            create.setTag(0L);
            Instant now = Instant.now();
            create.setEnabled(FogHubBooking.allowed(FogHubBooking.firstStart(now), 1,
                    rules.optInt("days"), rules.optInt("max_length"), now));
        } else note(getString(R.string.foghub_booking_unavailable));
        if (notice != null) {
            message(notice);
            notice = null;
        }
        if (anchorPage == pageNumber) {
            View target = fields.findViewWithTag(focusedBooking);
            if (!fields.isInTouchMode() && target != null) target.requestFocus();
            else if (scrollOffset > 0) scroll.post(() -> {
                if (editorId == SCHEDULE && pageNumber == anchorPage) scroll.scrollTo(0, scrollOffset);
            });
        }
    }

    private void begin(FogHubBooking booking) {
        if (busy() || pendingWrite != null) return;
        rememberPosition();
        editorId = booking == null ? 0 : booking.id;
        start = booking == null ? FogHubBooking.firstStart(Instant.now()) : booking.start;
        length = booking == null ? 1 : booking.length;
        originalStart = booking == null ? null : booking.start;
        originalLength = length;
        editor(R.id.foghub_booking_date);
    }

    private void editor(int focus) {
        page(editorId == 0 ? R.string.foghub_booking_new : R.string.foghub_booking_edit_title);
        heading();
        choice(R.id.foghub_booking_date, R.string.foghub_booking_date_label, day(start.toLocalDate()), this::chooseDate);
        choice(R.id.foghub_booking_hour, R.string.foghub_booking_hour_label, FogHubBooking.HOUR.format(start),
                () -> chooseNumber(true));
        choice(R.id.foghub_booking_length, R.string.foghub_booking_length_label, getString(R.string.foghub_booking_hours, length),
                () -> chooseNumber(false));
        FogHubDisplay.row(fields, R.string.foghub_booking_delay, getString(R.string.foghub_booking_minutes, rules.optInt("delay")));
        FogHubDisplay.row(fields, R.string.foghub_booking_penalty, FogHubDisplay.money(this, rules.optInt("penalty") * 100L));
        Button submit = primary(getString(editorId == 0 ? R.string.foghub_booking_create : R.string.foghub_booking_save), this::submit);
        submit.setId(R.id.foghub_booking_submit);
        if (!FogHubBooking.allowed(start, length, rules.optInt("days"), rules.optInt("max_length"), Instant.now())) {
            submit.setEnabled(false);
            message(getString(R.string.foghub_booking_invalid_slot));
        }
        View target = fields.findViewById(focus);
        if (target != null && !target.isInTouchMode()) target.requestFocus();
    }

    private void choice(int id, int label, String value, Runnable choose) {
        LinearLayout row = FogHubDisplay.row(fields, label, value + "  ›");
        row.setId(id);
        row.setFocusable(true);
        row.setBackgroundResource(R.drawable.foghub_navigation_item);
        row.setContentDescription(getString(label) + ", " + value);
        row.setOnClickListener(v -> { if (!busy()) choose.run(); });
    }

    private void chooseDate() {
        Instant now = Instant.now();
        LocalDateTime first = FogHubBooking.firstStart(now);
        LocalDate last = LocalDateTime.ofInstant(now, FogHubBooking.MOSCOW).toLocalDate().plusDays(rules.optInt("days"));
        if (first.toLocalDate().isAfter(last)) {
            message(getString(R.string.foghub_booking_invalid_slot));
            return;
        }
        LocalDate selected = start.toLocalDate();
        if (selected.isBefore(first.toLocalDate())) selected = first.toLocalDate();
        if (selected.isAfter(last)) selected = last;
        DatePickerDialog picker = new DatePickerDialog(this, (view, year, month, dayOfMonth) -> {
            start = LocalDate.of(year, month + 1, dayOfMonth).atTime(start.getHour(), 0);
            if (start.isBefore(first)) start = first;
            editor(R.id.foghub_booking_date);
        }, selected.getYear(), selected.getMonthValue() - 1, selected.getDayOfMonth());
        // DatePicker stores limits as device-local midnights. The bound calendar dates are Moscow dates.
        ZoneId displayZone = ZoneId.systemDefault();
        picker.getDatePicker().setMinDate(first.toLocalDate().atStartOfDay(displayZone).toInstant().toEpochMilli());
        picker.getDatePicker().setMaxDate(last.atStartOfDay(displayZone).toInstant().toEpochMilli());
        picker.show();
    }

    private void chooseNumber(boolean hour) {
        LocalDateTime first = FogHubBooking.firstStart(Instant.now());
        LocalDate last = LocalDate.now(FogHubBooking.MOSCOW).plusDays(rules.optInt("days"));
        if (hour && (start.toLocalDate().isBefore(first.toLocalDate()) || start.toLocalDate().isAfter(last))) {
            chooseDate();
            return;
        }
        int min = hour ? (start.toLocalDate().equals(first.toLocalDate()) ? first.getHour() : 0) : 1;
        int max = hour ? 23 : rules.optInt("max_length");
        if (max < min) {
            message(getString(R.string.foghub_booking_invalid_slot));
            return;
        }
        int checked = Math.max(min, Math.min(max, hour ? start.getHour() : length)) - min;
        List<String> labels = new AbstractList<>() {
            @Override public int size() { return max - min + 1; }
            @Override public String get(int index) {
                int value = min + index;
                return hour ? FogHubBooking.HOUR.format(LocalTime.of(value, 0)) : getString(R.string.foghub_booking_hours, value);
            }
        };
        ArrayAdapter<String> choices = new ArrayAdapter<>(this, android.R.layout.select_dialog_singlechoice, labels);
        AlertDialog picker = new AlertDialog.Builder(this)
                .setTitle(hour ? R.string.foghub_booking_hour_label : R.string.foghub_booking_length_label)
                .setNegativeButton(android.R.string.cancel, null)
                .setSingleChoiceItems(choices, checked, (dialog, index) -> {
                    if (hour) start = start.toLocalDate().atTime(min + index, 0);
                    else length = min + index;
                    dialog.dismiss();
                    editor(hour ? R.id.foghub_booking_hour : R.id.foghub_booking_length);
                }).show();
        if (!picker.getListView().isInTouchMode()) {
            picker.getListView().requestFocus();
            picker.getListView().setSelection(checked);
        }
    }

    private void submit() {
        if (busy() || pendingWrite != null) return;
        if (editorId > 0) verify(editorId, originalStart, originalLength, this::saveSlot);
        else saveSlot();
    }

    private void saveSlot() {
        if (!FogHubBooking.allowed(start, length, rules.optInt("days"), rules.optInt("max_length"), Instant.now())) {
            message(getString(R.string.foghub_booking_invalid_slot));
            return;
        }
        write(editorId == 0 ? Endpoint.CREATE_BOOKING : Endpoint.UPDATE_BOOKING, editorId,
                null, FogHubBooking.body(pcId, editorId, start, length));
    }

    private void confirmCancel(FogHubBooking booking) {
        if (busy() || pendingWrite != null) return;
        rememberPosition();
        new AlertDialog.Builder(this).setTitle(R.string.foghub_booking_cancel_question)
                .setMessage(pcName + "\n" + day(booking.start.toLocalDate()) + ", " + interval(booking)
                        + "\n" + getString(R.string.foghub_booking_timezone))
                .setNegativeButton(android.R.string.no, null)
                .setPositiveButton(R.string.foghub_booking_cancel, (d, w) -> verify(booking.id, booking.start, booking.length,
                        () -> write(Endpoint.DELETE_BOOKING, booking.id, Collections.singletonMap("id", String.valueOf(booking.id)), null)))
                .show();
    }

    private void write(Endpoint operation, long target, Map<String, String> query, JSONObject body) {
        if (busy() || pendingWrite != null) return;
        pendingId = target;
        pendingWrite = operation;
        reconciling = false;
        request(operation, query, body, data -> {
            if (operation != Endpoint.DELETE_BOOKING) {
                FogHubBooking saved = FogHubBooking.read(data.optJSONObject("booking"), pcId);
                if (saved == null || (target > 0 && saved.id != target) || !saved.matchesPlannedSlot(start, length)) {
                    reload();
                    return;
                }
            }
            pendingWrite = null;
            editorId = SCHEDULE;
            notice = getString(operation == Endpoint.DELETE_BOOKING
                    ? R.string.foghub_booking_cancelled : R.string.foghub_booking_saved);
            reload();
        }, this::writeFailed);
    }

    private void writeFailed(IOException error) {
        if (!(error instanceof ApiException api) || api.status < 400 || api.status >= 500) {
            reload();
            return;
        }
        pendingWrite = null;
        if (editorId != SCHEDULE && api.status != 403 && api.status != 404) {
            message(errorText(error));
            if (api.status == 422 && !fields.isInTouchMode()) {
                int id = api.fieldError("length") != null ? R.id.foghub_booking_length
                        : api.fieldError("time") != null ? R.id.foghub_booking_hour : R.id.foghub_booking_date;
                fields.findViewById(id).requestFocus();
            }
            return;
        }
        editorId = SCHEDULE;
        notice = errorText(error);
        reload();
    }

    @Override void back() {
        if (pendingWrite != null && !reconciling) {
            cancelRequest();
            reload();
        } else if (editorId == SCHEDULE || pendingWrite != null) {
            super.back();
        } else {
            cancelRequest();
            editorId = SCHEDULE;
            if (bookings == null) reload();
            else schedule();
        }
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        rememberPosition();
        state.putInt("page", pageNumber);
        state.putInt("anchorPage", anchorPage);
        state.putInt("offset", scrollOffset);
        state.putLong("focusedBooking", focusedBooking);
        state.putLong("editor", editorId);
        state.putInt("length", length);
        if (start != null) state.putString("start", start.toString());
        if (editorId > 0 && originalStart != null) {
            state.putString("original", originalStart.toString());
            state.putInt("originalLength", originalLength);
        }
        if (pendingWrite != null) {
            state.putString("write", pendingWrite.name());
            state.putLong("target", pendingId);
        }
    }
}
