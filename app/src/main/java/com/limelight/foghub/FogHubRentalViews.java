package com.limelight.foghub;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;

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
