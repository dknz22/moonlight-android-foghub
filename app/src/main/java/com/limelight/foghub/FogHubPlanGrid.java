package com.limelight.foghub;

import android.content.Context;
import android.text.Layout;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.GridLayout;
import android.widget.RadioButton;

import com.limelight.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.function.Consumer;

public final class FogHubPlanGrid extends GridLayout {
    private RadioButton checked;
    private int measuredWidth = -1;
    private int columns = 1;

    public FogHubPlanGrid(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void bind(JSONArray plans, int selectedId, Consumer<JSONObject> select) {
        LayoutInflater inflater = LayoutInflater.from(getContext());
        int mint = getResources().getColor(R.color.foghub_wallet_mint);
        for (int i = 0; i < plans.length(); i++) {
            JSONObject plan = plans.optJSONObject(i);
            View cell = inflater.inflate(R.layout.foghub_wallet_plan_tile, this, false);
            RadioButton radio = cell.findViewById(R.id.foghub_wallet_plan_tile);
            String price = FogHubDisplay.money(getContext(), plan.optLong("price") * 100L);
            long bonus = plan.optLong("bonus");
            if (bonus > 0) {
                String extra = getResources().getString(R.string.foghub_plan_bonus,
                        FogHubDisplay.money(getContext(), bonus * 100L));
                SpannableString label = new SpannableString(price + "\n" + extra);
                int start = price.length() + 1;
                label.setSpan(new RelativeSizeSpan(0.68f), start, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                label.setSpan(new ForegroundColorSpan(mint), start, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                radio.setText(label);
                radio.setContentDescription(price + ", " + extra);
            } else {
                radio.setText(price);
            }
            radio.setTag(plan);
            View tick = cell.findViewById(R.id.foghub_wallet_plan_check);
            radio.setOnCheckedChangeListener((button, on) -> tick.setVisibility(on ? VISIBLE : GONE));
            radio.setOnClickListener(v -> {
                if (checked != null && checked != radio) checked.setChecked(false);
                checked = radio;
                radio.setChecked(true);
                select.accept(plan);
            });
            addView(cell);
            if (selectedId == plan.optInt("id") || selectedId == 0 && i == 0) {
                checked = radio;
                radio.setChecked(true);
            }
        }
        if (checked != null) select.accept((JSONObject) checked.getTag());
    }

    JSONObject selectedPlan() {
        return checked == null ? null : (JSONObject) checked.getTag();
    }

    private RadioButton radioAt(int index) {
        return getChildAt(index).findViewById(R.id.foghub_wallet_plan_tile);
    }

    void focusPlan(int id) {
        for (int i = 0; i < getChildCount(); i++) {
            RadioButton radio = radioAt(i);
            if (((JSONObject) radio.getTag()).optInt("id") == id) {
                radio.requestFocus();
                return;
            }
        }
        if (getChildCount() != 0) (checked == null ? radioAt(0) : checked).requestFocus();
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        for (int i = 0; i < getChildCount(); i++) radioAt(i).setEnabled(enabled);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        if (width > 0 && width != measuredWidth && getChildCount() > 0) {
            measuredWidth = width;
            float density = getResources().getDisplayMetrics().density;
            int gap = Math.round(6 * density);
            int minWidth = Math.round(80 * density);
            for (int i = 0; i < getChildCount(); i++) {
                RadioButton radio = radioAt(i);
                int labelWidth = (int) Math.ceil(Layout.getDesiredWidth(radio.getText(), radio.getPaint()));
                minWidth = Math.max(minWidth, labelWidth + radio.getPaddingLeft() + radio.getPaddingRight());
            }
            columns = Math.max(1, Math.min(3, (width + gap) / (minWidth + gap)));
            for (int i = 0; i < getChildCount(); i++) {
                int column = i % columns;
                LayoutParams params = new LayoutParams(spec(i / columns, FILL), spec(column, FILL));
                params.width = (column + 1) * (width + gap) / columns - column * (width + gap) / columns - gap;
                params.height = LayoutParams.WRAP_CONTENT;
                params.setMargins(0, i < columns ? 0 : gap, 0, 0);
                params.setMarginStart(column == 0 ? 0 : gap);
                getChildAt(i).setLayoutParams(params);
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setCollectionInfo(AccessibilityNodeInfo.CollectionInfo.obtain(
                (getChildCount() + columns - 1) / columns, columns, false,
                AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE));
    }
}
