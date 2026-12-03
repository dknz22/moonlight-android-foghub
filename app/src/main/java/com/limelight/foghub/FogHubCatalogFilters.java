package com.limelight.foghub;

import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.limelight.R;

import java.math.BigDecimal;
import java.text.DecimalFormatSymbols;
import java.util.function.Consumer;

/** Widgets and the editable draft of the computer filters. */
final class FogHubCatalogFilters {
    private final FogHubCatalogActivity host;
    private final LinearLayout body;
    private final ScrollView scroll;
    private final Button reset, apply;
    private Spinner order;
    private Button region;
    private EditText ping, price, rating;
    private int regionId;
    private String regionLabel;

    FogHubCatalogFilters(FogHubCatalogActivity host, View root) {
        this.host = host;
        body = root.findViewById(R.id.foghub_filter_fields);
        scroll = root.findViewById(R.id.foghub_filter_scroll);
        scroll.setFocusable(false);
        reset = root.findViewById(R.id.foghub_filter_reset);
        apply = root.findViewById(R.id.foghub_filter_apply);
        region = root.findViewById(R.id.foghub_filter_region);
        FogHubDisplay.fitWidth(scroll, root.findViewById(R.id.foghub_filter_body));
    }

    void computers(FogHubPcFilter filter, String regionName, Bundle draft, Runnable chooseRegion,
                   Consumer<FogHubPcFilter> submit) {
        selectRegion(draft.getInt("region", filter.region), regionName);
        region.setOnClickListener(v -> chooseRegion.run());
        ping = number(R.string.foghub_catalog_max_ping, false, draft.getString("ping", filter.maxPing < 0 ? "" : String.valueOf(filter.maxPing)),
                "10", "20", "30", "50", "100");
        price = number(R.string.foghub_catalog_max_price, true, draft.getString("price", filter.maxPrice < 0 ? "" : localized(BigDecimal.valueOf(filter.maxPrice, 2))),
                "30", "50", "80", "100", "150");
        rating = number(R.string.foghub_catalog_min_rating, true, draft.getString("rating", filter.minRating < 0 ? "" : localized(BigDecimal.valueOf(filter.minRating))),
                "3", "4", localized(BigDecimal.valueOf(4.5)), localized(BigDecimal.valueOf(4.8)), "5");
        order = choices(R.string.foghub_catalog_order, host.getResources().getStringArray(R.array.foghub_pc_orders));
        order.setSelection(draft.getInt("order", filter.order.ordinal()));
        reset.setOnClickListener(v -> {
            selectRegion(0, host.getString(R.string.foghub_all_regions));
            order.setSelection(0);
            for (EditText field : new EditText[]{ping, price, rating}) { field.setText(""); field.setError(null); }
        });
        apply.setOnClickListener(v -> {
            long delay = boundary(ping, 0, Integer.MAX_VALUE);
            long kopeks = boundary(price, 2, Long.MAX_VALUE);
            BigDecimal stars = decimal(rating);
            if (stars != null && (stars.signum() < 0 || stars.compareTo(BigDecimal.valueOf(5)) > 0)) {
                rating.setError(host.getString(R.string.foghub_catalog_rating_invalid));
            }
            for (EditText field : new EditText[]{ping, price, rating}) {
                if (field.getError() != null) {
                    field.requestFocus();
                    return;
                }
            }
            submit.accept(new FogHubPcFilter(regionId, (int) delay, kopeks, stars == null ? -1 : stars.doubleValue(),
                    FogHubPcFilter.Order.values()[order.getSelectedItemPosition()]));
        });
        if (!region.isInTouchMode()) region.requestFocus();
        int y = draft.getInt("scroll");
        if (y != 0) scroll.post(() -> scroll.scrollTo(0, y));
    }

    private String localized(BigDecimal value) {
        char separator = DecimalFormatSymbols.getInstance(host.getResources().getConfiguration().locale).getDecimalSeparator();
        return value.stripTrailingZeros().toPlainString().replace('.', separator);
    }

    private void addLabel(int title, View control) {
        TextView label = new TextView(host);
        label.setText(title);
        label.setTextSize(15);
        label.setPadding(0, host.dp(12), 0, host.dp(6));
        control.setId(View.generateViewId());
        label.setLabelFor(control.getId());
        control.setMinimumHeight(host.dp(48));
        body.addView(label, -1, -2);
    }

    private Spinner choices(int title, String[] items) {
        Spinner spinner = new Spinner(host);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(host, android.R.layout.simple_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        addLabel(title, spinner);
        FrameLayout frame = new FrameLayout(host);
        frame.setBackgroundResource(R.drawable.foghub_wallet_receipt_field);
        frame.setAddStatesFromChildren(true);
        frame.addView(spinner, -1, -2);
        body.addView(frame, -1, -2);
        return spinner;
    }

    private EditText number(int label, boolean decimal, String value, String... suggestions) {
        AutoCompleteTextView input = new AutoCompleteTextView(host);
        input.setBackgroundResource(R.drawable.foghub_wallet_receipt_field);
        input.setPadding(host.dp(14), host.dp(8), host.dp(14), host.dp(8));
        input.setSingleLine();
        input.setKeyListener(DigitsKeyListener.getInstance(decimal ? "0123456789.," : "0123456789"));
        input.setRawInputType(InputType.TYPE_CLASS_NUMBER | (decimal ? InputType.TYPE_NUMBER_FLAG_DECIMAL : 0));
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        input.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        input.setHint(R.string.foghub_catalog_unlimited);
        input.setText(value, false);
        addLabel(label, input);
        if (FogHubCatalog.enableTvKeyboard(input)) {
            // Android TV gives the IME focus. A separate D-pad target keeps all presets available.
            LinearLayout row = new LinearLayout(host);
            row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
            ImageButton presets = new ImageButton(host);
            presets.setId(View.generateViewId());
            input.setNextFocusRightId(presets.getId());
            presets.setNextFocusLeftId(input.getId());
            presets.setImageResource(android.R.drawable.arrow_down_float);
            presets.setBackgroundResource(R.drawable.foghub_wallet_outline);
            presets.setContentDescription(host.getString(R.string.foghub_catalog_quick_values, host.getString(label)));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(host.dp(48), host.dp(48));
            size.setMarginStart(host.dp(6));
            row.addView(presets, size);
            presets.setOnClickListener(v -> {
                PopupMenu menu = new PopupMenu(host, presets);
                for (String suggestion : suggestions) menu.getMenu().add(suggestion);
                menu.setOnMenuItemClickListener(item -> {
                    input.setText(item.getTitle(), false);
                    input.setSelection(input.length());
                    input.setError(null);
                    return true;
                });
                menu.show();
            });
            body.addView(row, -1, -2);
        } else {
            input.setThreshold(1);
            input.setAdapter(new ArrayAdapter<>(host, android.R.layout.simple_dropdown_item_1line, suggestions));
            input.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, android.R.drawable.arrow_down_float, 0);
            input.setOnClickListener(v -> input.showDropDown());
            body.addView(input, -1, -2);
        }
        return input;
    }

    private BigDecimal decimal(EditText field) {
        field.setError(null);
        String value = field.getText().toString().trim();
        if (value.isEmpty()) return null;
        try {
            return new BigDecimal(value.replace(',', '.'));
        } catch (NumberFormatException e) {
            field.setError(host.getString(R.string.foghub_catalog_number_invalid));
            return null;
        }
    }

    private long boundary(EditText input, int scale, long max) {
        BigDecimal value = decimal(input);
        if (value == null) return -1;
        try {
            long result = value.movePointRight(scale).longValueExact();
            if (result >= 0 && result <= max) return result;
        } catch (ArithmeticException ignored) {}
        input.setError(host.getString(R.string.foghub_catalog_number_invalid));
        return -1;
    }

    int selectedRegion() {
        return regionId;
    }

    void selectRegion(int id, String name) {
        regionId = id;
        regionLabel = name;
        region.setText(host.getString(R.string.foghub_catalog_selected_region, name));
    }

    Bundle save() {
        Bundle state = new Bundle();
        state.putInt("scroll", scroll.getScrollY());
        state.putInt("region", regionId);
        state.putString("regionName", regionLabel);
        state.putString("ping", ping.getText().toString());
        state.putString("price", price.getText().toString());
        state.putString("rating", rating.getText().toString());
        state.putInt("order", order.getSelectedItemPosition());
        return state;
    }
}
