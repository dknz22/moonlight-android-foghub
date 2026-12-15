package com.limelight.foghub;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;

import org.json.JSONObject;

/** Presentation shared by the connection details and this PC's booking schedule. */
final class FogHubRentalViews {
    private FogHubRentalViews() {}

    static void heading(View heading, String name, CharSequence subtitle, String rate, Runnable favorite) {
        FogHubDisplay.pcHeading(heading, name, favorite);
        FogHubDisplay.setOptional(heading.findViewById(R.id.foghub_pc_details), subtitle);
        FogHubDisplay.setOptional(heading.findViewById(R.id.foghub_quoted_rate), rate);
    }

    static LinearLayout group(LinearLayout parent) {
        LinearLayout group = (LinearLayout) LayoutInflater.from(parent.getContext())
                .inflate(R.layout.foghub_rental_group, parent, false);
        parent.addView(group);
        return group;
    }

    static void row(LinearLayout parent, int icon, int label, CharSequence value) {
        if (TextUtils.isEmpty(value)) return;
        View row = LayoutInflater.from(parent.getContext()).inflate(R.layout.foghub_rental_row, parent, false);
        ((ImageView) row.findViewById(R.id.foghub_rental_row_icon)).setImageResource(icon);
        ((TextView) row.findViewById(R.id.foghub_rental_row_label)).setText(label);
        ((TextView) row.findViewById(R.id.foghub_rental_row_value)).setText(value);
        parent.addView(row);
    }

    static void fitFeatures(LinearLayout columns) {
        boolean wide = columns.getResources().getConfiguration().screenWidthDp >= 640
                && columns.getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
                && columns.getChildAt(1).getVisibility() == View.VISIBLE;
        columns.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        int gap = Math.round(12 * columns.getResources().getDisplayMetrics().density);
        LinearLayout rows = columns.findViewById(R.id.foghub_features);
        float density = columns.getResources().getDisplayMetrics().density;
        int padding = Math.round((wide ? 3 : 8) * density);
        for (int i = 1; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            row.setMinimumHeight(Math.round((wide ? 32 : 46) * density));
            row.setPadding(row.getPaddingLeft(), padding, row.getPaddingRight(), padding);
        }
        for (int i = 0; i < columns.getChildCount(); i++) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(wide ? 0 : -1, -2,
                    wide ? (i == 0 ? 2 : 3) : 0);
            if (i == 1) {
                if (wide) size.setMarginStart(gap);
                else size.topMargin = gap;
            }
            columns.getChildAt(i).setLayoutParams(size);
        }
    }

    static void features(LinearLayout body, JSONObject pc) {
        LinearLayout columns = body.findViewById(R.id.foghub_quote_columns);
        LinearLayout features = body.findViewById(R.id.foghub_features);
        String display = FogHubPcFeatures.modes(pc).replace("|", " | ");
        if (display.contains("*")) display += "\n" + body.getContext().getString(R.string.foghub_feature_virtual);
        row(features, R.drawable.ic_foghub_catalog_monitor, R.string.foghub_feature_screen, display);
        flagRow(features, R.drawable.ic_foghub_mic, R.string.foghub_feature_mic, FogHubPcFeatures.microphone(pc),
                R.string.foghub_feature_supported, R.string.foghub_feature_unsupported);
        flagRow(features, R.drawable.ic_foghub_calendar, R.string.foghub_feature_booking, FogHubPcFeatures.booking(pc),
                R.string.foghub_feature_yes, R.string.foghub_feature_no);
        flagRow(features, R.drawable.ic_foghub_install, R.string.foghub_feature_install, FogHubPcFeatures.flag(pc, "free_install"),
                R.string.foghub_feature_allowed, R.string.foghub_feature_denied);
        boolean empty = features.getChildCount() == 1;
        if (empty) features.setVisibility(View.GONE);

        LinearLayout specs = body.findViewById(R.id.foghub_specs_rows);
        row(specs, R.drawable.ic_foghub_gpu, R.string.foghub_feature_gpu, FogHubDisplay.text(pc, "gpu"));
        row(specs, R.drawable.ic_foghub_cpu, R.string.foghub_feature_cpu, FogHubDisplay.text(pc, "cpu"));
        int ram = pc.optInt("ram");
        if (ram > 0) row(specs, R.drawable.ic_foghub_cpu, R.string.foghub_feature_ram,
                body.getContext().getString(R.string.foghub_feature_gb, ram));
        if (specs.getChildCount() == 0) {
            body.findViewById(R.id.foghub_specs).setVisibility(View.GONE);
            if (empty) columns.getChildAt(1).setVisibility(View.GONE);
        }
        Button toggle = body.findViewById(R.id.foghub_specs_toggle);
        toggle.setText(body.getContext().getString(R.string.foghub_feature_specs) + "  ▾");
        toggle.setOnClickListener(v -> {
            boolean open = specs.getVisibility() != View.VISIBLE;
            specs.setVisibility(open ? View.VISIBLE : View.GONE);
            toggle.setText(v.getContext().getString(R.string.foghub_feature_specs) + (open ? "  ▴" : "  ▾"));
        });
        fitFeatures(columns);
    }

    private static void flagRow(LinearLayout parent, int icon, int label, Boolean flag, int yes, int no) {
        if (flag != null) row(parent, icon, label, parent.getContext().getString(flag ? yes : no));
    }

    static TextView notice(LinearLayout parent, String message) {
        TextView notice = (TextView) LayoutInflater.from(parent.getContext()).inflate(R.layout.foghub_rental_notice, parent, false);
        notice.setText(message);
        parent.addView(notice);
        return notice;
    }

    static Button primary(LinearLayout parent, int label, Runnable action) {
        Button button = (Button) LayoutInflater.from(parent.getContext()).inflate(R.layout.foghub_rental_primary, parent, false);
        button.setText(label);
        button.setOnClickListener(v -> action.run());
        parent.addView(button);
        return button;
    }
}
