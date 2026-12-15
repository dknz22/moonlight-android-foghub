package com.limelight.grid;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;

import com.limelight.PcView;
import com.limelight.R;
import com.limelight.foghub.FogHubHome;

import java.util.ArrayList;
import java.util.Collections;

public class PcGridAdapter extends BaseAdapter {
    private final ArrayList<PcView.ComputerObject> computers = new ArrayList<>();
    private final FogHubHome home;

    public PcGridAdapter(FogHubHome home) {
        this.home = home;
    }

    public void addComputer(PcView.ComputerObject computer) {
        computers.add(computer);
        Collections.sort(computers, (a, b) -> a.details.name.compareToIgnoreCase(b.details.name));
    }

    public boolean removeComputer(PcView.ComputerObject computer) {
        return computers.remove(computer);
    }

    @Override public int getCount() { return computers.size(); }
    @Override public PcView.ComputerObject getItem(int position) { return computers.get(position); }
    @Override public long getItemId(int position) { return getItem(position).details.uuid.hashCode(); }
    @Override public boolean hasStableIds() { return true; }

    @Override public View getView(int position, View row, ViewGroup parent) {
        if (row == null) row = LayoutInflater.from(parent.getContext()).inflate(R.layout.pc_grid_item, parent, false);
        home.bind(row, getItem(position).details);
        return row;
    }
}
