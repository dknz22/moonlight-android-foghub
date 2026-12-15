package com.limelight.foghub;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;

import com.limelight.R;

/** Wrap whole fields first. Only a value wider than the row wraps within its TextView. */
public final class FogHubCardRow extends ViewGroup {
    private final Paint divider = new Paint();
    private final int gap, rowGap;
    private final boolean specs;

    public FogHubCardRow(Context context, AttributeSet attrs) {
        super(context, attrs);
        specs = getId() == R.id.foghub_home_specs;
        float density = getResources().getDisplayMetrics().density;
        gap = Math.round((specs ? 14 : 10) * density);
        rowGap = Math.round(4 * density);
        if (specs) {
            divider.setColor(getResources().getColor(R.color.foghub_wallet_divider));
            divider.setStrokeWidth(Math.max(1, density));
            setWillNotDraw(false);
        }
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = 0, used = 0, line = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View field = getChildAt(i);
            if (field.getVisibility() == GONE) continue;
            field.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            if (used > 0 && used + gap + field.getMeasuredWidth() > width) {
                height += line + rowGap;
                line = used = 0;
            }
            used += (used == 0 ? 0 : gap) + field.getMeasuredWidth();
            line = Math.max(line, field.getMeasuredHeight());
        }
        setMeasuredDimension(width, resolveSize(Math.max(getSuggestedMinimumHeight(), height + line), heightSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l, top = 0;
        for (int start = 0; start < getChildCount();) {
            int end = start, used = 0, height = 0, count = 0;
            for (; end < getChildCount(); end++) {
                View field = getChildAt(end);
                if (field.getVisibility() == GONE) continue;
                int next = used + (count == 0 ? 0 : gap) + field.getMeasuredWidth();
                if (count > 0 && next > width) break;
                used = next;
                height = Math.max(height, field.getMeasuredHeight());
                count++;
            }
            if (start == 0 && end == getChildCount()) top = (getHeight() - height) / 2;
            int spacing = specs && count > 1 ? gap + (width - used) / (count - 1) : gap;
            int x = 0;
            for (int i = start; i < end; i++) {
                View field = getChildAt(i);
                if (field.getVisibility() == GONE) continue;
                int w = field.getMeasuredWidth(), h = field.getMeasuredHeight();
                int left = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? width - x - w : x;
                int y = top + (height - h) / 2;
                field.layout(left, y, left + w, y + h);
                x += w + spacing;
            }
            top += height + rowGap;
            start = end;
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        View previous = null;
        for (int i = 0; i < getChildCount(); i++) {
            View field = getChildAt(i);
            if (field.getVisibility() == GONE) continue;
            if (previous != null && previous.getBottom() > field.getTop()) {
                float x = getLayoutDirection() == LAYOUT_DIRECTION_RTL
                        ? (previous.getLeft() + field.getRight()) / 2f
                        : (previous.getRight() + field.getLeft()) / 2f;
                canvas.drawLine(x, field.getTop(), x, field.getBottom(), divider);
            }
            previous = field;
        }
    }
}
