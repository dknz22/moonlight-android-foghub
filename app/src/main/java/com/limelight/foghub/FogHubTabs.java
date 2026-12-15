package com.limelight.foghub;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.limelight.R;

import java.util.function.IntConsumer;

final class FogHubTabs extends LinearLayout {
    static final int HOME = -1, GAMES = 0, PCS = 1, PROFILE = 2;
    private static final int[] LABELS = {R.string.foghub_home, R.string.foghub_games,
            R.string.foghub_pcs, R.string.foghub_catalog_profile};
    private static final int[] ICONS = {R.drawable.ic_foghub_home, R.drawable.ic_foghub_gamepad,
            R.drawable.ic_foghub_catalog_monitor, R.drawable.ic_foghub_profile_user};
    private static final int[] IDS = {R.id.foghub_nav_home, R.id.foghub_nav_games,
            R.id.foghub_nav_pcs, R.id.foghub_nav_profile};
    private final TextView[] labels = new TextView[LABELS.length];

    FogHubTabs(Context context, IntConsumer onTab) {
        super(context);
        setBaselineAligned(false);
        setBackgroundResource(R.color.foghub_wallet_surface);
        float density = getResources().getDisplayMetrics().density;
        int size = Math.round(23 * density);
        for (int i = 0; i < LABELS.length; i++) {
            int tab = i - 1;
            FrameLayout cell = new FrameLayout(context);
            cell.setId(IDS[i]);
            cell.setBackgroundResource(R.drawable.foghub_navigation_item);
            cell.setMinimumHeight(getResources().getDimensionPixelSize(R.dimen.foghub_home_nav_height));
            cell.setFocusable(true);
            cell.setOnClickListener(v -> onTab.accept(tab));
            cell.setContentDescription(context.getText(LABELS[i]));

            // Center the whole icon and label, keeping the full cell as the focus target.
            TextView label = labels[i] = new TextView(context);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setGravity(Gravity.CENTER);
            label.setText(LABELS[i]);
            label.setTextSize(12);
            label.setIncludeFontPadding(false);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            Drawable icon = context.getDrawable(ICONS[i]).mutate();
            icon.setBounds(0, 0, size, size);
            label.setCompoundDrawables(null, icon, null, null);
            label.setCompoundDrawablePadding(Math.round(4 * density));
            cell.addView(label, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT,
                    LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            addView(cell, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        }
    }

    @Override protected void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        int height = getResources().getDimensionPixelSize(R.dimen.foghub_home_nav_height);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setMinimumHeight(height);
    }

    View item(int tab) {
        return getChildAt(tab + 1);
    }

    void select(int tab) {
        for (int i = 0; i < getChildCount(); i++) {
            View cell = getChildAt(i);
            boolean selected = i == tab + 1;
            cell.setSelected(selected);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) cell.setFocusedByDefault(selected);
            int color = getResources().getColor(selected ? R.color.foghub_wallet_mint : R.color.foghub_wallet_secondary);
            labels[i].setTextColor(color);
            labels[i].getCompoundDrawables()[1].setTint(color);
        }
    }

    // Shoulders reach the bar even from an endlessly paginated catalog.
    boolean handleShoulder(KeyEvent event) {
        int key = event.getKeyCode();
        if (!isShown() || (key != KeyEvent.KEYCODE_BUTTON_L1 && key != KeyEvent.KEYCODE_BUTTON_R1)) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            int i = indexOfChild(getFocusedChild());
            if (i < 0) {
                for (i = 0; i < getChildCount(); i++) if (getChildAt(i).isSelected()) break;
            } else {
                i = (i + (key == KeyEvent.KEYCODE_BUTTON_L1 ? -1 : 1) + getChildCount()) % getChildCount();
            }
            if (i < getChildCount()) getChildAt(i).requestFocusFromTouch();
        }
        return true;
    }
}
