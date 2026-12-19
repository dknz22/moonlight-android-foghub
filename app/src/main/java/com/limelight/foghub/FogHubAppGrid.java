package com.limelight.foghub;

import android.app.Activity;
import android.content.Intent;
import android.database.DataSetObserver;
import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListAdapter;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.preferences.PreferenceConfiguration;

/** Adds a local action without inserting a synthetic app into the host's list. */
public final class FogHubAppGrid extends BaseAdapter {
    private final Activity host;
    private final ListAdapter apps;
    private final Intent close;

    public static ListAdapter wrap(Activity host, ListAdapter apps) {
        Intent source = host.getIntent();
        long session = source.getLongExtra(FogHubSessionsActivity.CLOSE_TARGET, 0);
        int pc = source.getIntExtra("pc", 0);
        String owner = source.getStringExtra(FogHubSessionsActivity.SESSION_REVISION);
        if (session <= 0 || pc <= 0 || owner == null) return apps;
        return new FogHubAppGrid(host, apps, FogHubSessionsActivity.forClose(host, pc, session, owner)
                .setAction(FogHubSessionsActivity.RETURN_AFTER_CLOSE));
    }

    private FogHubAppGrid(Activity host, ListAdapter apps, Intent close) {
        this.host = host;
        this.apps = apps;
        this.close = close;
    }

    public void openConfirmation() {
        host.startActivity(close);
    }

    public void selectApp(AbsListView grid) {
        grid.setSelector(R.drawable.foghub_session_focus);
        grid.setDrawSelectorOnTop(true);
        // Android 15 can reset the selection when the grid first attaches to the window.
        grid.post(() -> {
            if (grid.isAttachedToWindow() && grid.getAdapter() == this) focusLauncher(grid);
        });
    }

    private void focusLauncher(AbsListView grid) {
        for (int i = 1; i < getCount(); i++) {
            if ("Playnite".equalsIgnoreCase(getItem(i).toString())) {
                grid.setSelection(i);
                return;
            }
        }
        if (getCount() > 1) grid.setSelection(1);
    }

    @Override public void registerDataSetObserver(DataSetObserver observer) {
        apps.registerDataSetObserver(observer);
    }

    @Override public void unregisterDataSetObserver(DataSetObserver observer) {
        apps.unregisterDataSetObserver(observer);
    }

    @Override public int getCount() { return apps.getCount() + 1; }
    @Override public int getViewTypeCount() { return apps.getViewTypeCount() + 1; }
    @Override public int getItemViewType(int pos) {
        return pos == 0 ? apps.getViewTypeCount() : apps.getItemViewType(pos - 1);
    }
    @Override public Object getItem(int pos) { return pos == 0 ? null : apps.getItem(pos - 1); }
    @Override public long getItemId(int pos) { return pos == 0 ? -1 : apps.getItemId(pos - 1); }

    @Override public View getView(int pos, View row, ViewGroup parent) {
        if (pos != 0) return apps.getView(pos - 1, row, parent);
        if (row != null) return row;
        boolean small = PreferenceConfiguration.readPreferences(host).smallIconMode;
        row = LayoutInflater.from(host).inflate(small ? R.layout.app_grid_item_small : R.layout.app_grid_item,
                parent, false);
        row.findViewById(R.id.grid_image).setBackgroundColor(Color.rgb(148, 37, 43));
        ImageView icon = row.findViewById(R.id.grid_overlay);
        icon.setImageResource(R.drawable.foghub_session_power);
        TextView label = row.findViewById(R.id.grid_text);
        label.setText(R.string.foghub_history_close);
        label.setTextColor(Color.WHITE);
        label.setTextSize(small ? 12 : 15);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        return row;
    }
}
