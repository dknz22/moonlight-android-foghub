package com.limelight.foghub;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.limelight.R;

import org.json.JSONObject;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Currency;
import java.util.Locale;

final class FogHubDisplay {
    private static Locale currencyLocale;
    private static NumberFormat currency;

    // Called on the UI thread when binding a price or displaying a quote.
    static String money(Context context, long kopeks) {
        Locale locale = context.getResources().getConfiguration().locale;
        if (!locale.equals(currencyLocale)) {
            currency = NumberFormat.getCurrencyInstance(locale);
            currency.setCurrency(Currency.getInstance("RUB"));
            currencyLocale = locale;
        }
        currency.setMinimumFractionDigits(kopeks % 100 == 0 ? 0 : 2);
        currency.setMaximumFractionDigits(2);
        return currency.format(BigDecimal.valueOf(kopeks, 2));
    }

    static String rate(Context context, long kopeks) {
        return context.getString(R.string.foghub_hourly_rate, money(context, kopeks));
    }

    static String pcStatus(Context context, JSONObject pc) {
        int state = pc.optInt("status", -1);
        if (state == 1) return context.getString(R.string.foghub_pc_online);
        if (state == 5) return context.getString(R.string.foghub_pc_busy);
        String label = text(pc, "status_text");
        if ("Офлайн".equalsIgnoreCase(label) || "Оффлайн".equalsIgnoreCase(label) ||
                "Не в сети".equalsIgnoreCase(label) || "Offline".equalsIgnoreCase(label)) {
            return context.getString(R.string.foghub_pc_offline);
        }
        return label;
    }

    static CharSequence withPcStatusDot(Context context, JSONObject pc, String text) {
        int state = pc.optInt("status", -1);
        int color = state == 1 ? accent(context) : state == 5 ? 0xFFFFC16B : Color.GRAY;
        SpannableString marked = new SpannableString("●  " + text);
        marked.setSpan(new ForegroundColorSpan(color), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return marked;
    }

    static void setOptional(TextView view, CharSequence text) {
        view.setText(text);
        view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    static int pingMillis(JSONObject pc) {
        Object value = pc == null ? null : pc.opt("ping");
        if (!(value instanceof Integer) && !(value instanceof Long)) return -1;
        return pingMillis(((Number) value).longValue());
    }

    static int pingMillis(long millis) {
        return millis >= 0 && millis <= Integer.MAX_VALUE ? Math.max(4, (int) millis) : -1;
    }

    static String ping(Context context, JSONObject pc) {
        int millis = pingMillis(pc);
        return millis < 0 ? null : context.getString(R.string.foghub_ping_ms, millis);
    }

    static double ratingValue(JSONObject pc, String key) {
        Object value = pc == null ? null : pc.opt(key);
        if (!(value instanceof Number)) return Double.NaN;
        double rating = ((Number) value).doubleValue();
        return rating >= 0 && rating <= 5 ? rating : Double.NaN;
    }

    static String rating(Context context, JSONObject pc, String key) {
        double rating = ratingValue(pc, key);
        return Double.isNaN(rating) ? null : context.getString(R.string.foghub_rating_value, rating);
    }

    static String launcher(JSONObject game, int selectedGame) {
        return selectedGame > 0 && game != null && game.optInt("game_id") == selectedGame
                ? text(game, "launcher_type") : "";
    }

    static String text(JSONObject object, String key) {
        Object value = object == null ? null : object.opt(key);
        return value instanceof String ? ((String) value).trim() : "";
    }

    static String pcDetails(JSONObject pc) {
        return details(text(pc, "region_name"), text(pc, "gpu"));
    }

    static String details(String first, String second) {
        if (first.isEmpty()) return second;
        return second.isEmpty() ? first : first + " · " + second;
    }

    static CharSequence limitText(int max, CharSequence source, int start, int end,
                                  CharSequence dest, int left, int right) {
        int remaining = max - Character.codePointCount(dest, 0, left)
                - Character.codePointCount(dest, right, dest.length());
        if (Character.codePointCount(source, start, end) <= remaining) return null;
        return remaining <= 0 ? "" : source.subSequence(start, Character.offsetByCodePoints(source, start, remaining));
    }

    static void pcHeading(View root, String name, Runnable favorite) {
        ((TextView) root.findViewById(R.id.foghub_pc_name)).setText(name);
        View bookmark = root.findViewById(R.id.foghub_pc_bookmark);
        if (favorite == null) {
            bookmark.setVisibility(View.GONE);
        } else {
            bookmark.setContentDescription(root.getContext().getString(R.string.foghub_pc_bookmark_label, name));
            bookmark.setOnClickListener(v -> favorite.run());
        }
    }

    static int accent(Context context) {
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.colorAccent, value, true);
        return value.data;
    }

    static LinearLayout sheet(LinearLayout parent) {
        Context context = parent.getContext();
        ScrollView scroll = new ScrollView(context);
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(16 * parent.getResources().getDisplayMetrics().density);
        body.setPadding(padding, padding, padding, padding);
        fitWidth(scroll, body);
        scroll.addView(body);
        parent.addView(scroll, -1, -1);
        return body;
    }

    static void fitWidth(View container, View body) {
        fitWidth(container, body, 520);
    }

    static void fitWidth(View container, View body, int maxWidthDp) {
        float density = container.getResources().getDisplayMetrics().density;
        container.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == or - ol) return;
            int margin = Math.max(Math.round(16 * density), (r - l - Math.round(maxWidthDp * density)) / 2);
            if (margin != body.getPaddingLeft()) {
                // Apply after this layout pass so Android also remeasures the children on rotation.
                body.post(() -> body.setPadding(margin, body.getPaddingTop(), margin, body.getPaddingBottom()));
            }
        });
    }

    static LinearLayout row(LinearLayout rows, int label, String value) {
        Context context = rows.getContext();
        float density = rows.getResources().getDisplayMetrics().density;
        LinearLayout line = new LinearLayout(context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(Math.round(48 * density));
        int gap = Math.round(6 * density);
        line.setPadding(0, gap, 0, gap);
        TextView caption = new TextView(context);
        caption.setText(label);
        line.addView(caption, new LinearLayout.LayoutParams(0, -2, 1));
        TextView detail = new TextView(context, null, android.R.attr.textAppearanceMedium);
        detail.setGravity(Gravity.END);
        detail.setText(value == null ? context.getString(R.string.foghub_value_unknown) : value);
        line.addView(detail, new LinearLayout.LayoutParams(0, -2, 1));
        rows.addView(line);
        return line;
    }

    static void primary(Button button) {
        button.setAllCaps(false);
        button.setBackgroundTintList(ColorStateList.valueOf(accent(button.getContext())));
        button.setTextColor(Color.BLACK);
    }
}
