package com.limelight.foghub;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;

import com.limelight.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

final class FogHubOperationAdapter extends BaseAdapter {
    private record Operation(long id, int kind, String heading, String title, String time,
                             String note, String amount, boolean credit) {}

    private final Context context;
    private final LayoutInflater inflater;
    private final DateFormat dayFormat;
    private final int creditColor;
    private final String[] typeNames = new String[3];
    private List<Operation> rows = Collections.emptyList();

    FogHubOperationAdapter(Context context) {
        this.context = context;
        inflater = LayoutInflater.from(context);
        dayFormat = FogHubOperationDate.headingFormat(context.getResources().getConfiguration().locale);
        creditColor = context.getResources().getColor(R.color.foghub_wallet_mint);
    }

    String typeName(int type) {
        return type > 0 && type < typeNames.length && typeNames[type] != null ? typeNames[type]
                : context.getString(R.string.foghub_operation_type_number, type);
    }

    void setItems(JSONArray items) {
        int count = items == null ? 0 : items.length();
        List<Operation> updated = new ArrayList<>(count);
        LocalDate previousDay = null;
        for (int i = 0; i < count; i++) {
            JSONObject item = items.optJSONObject(i);
            int kind = item.optInt("type");
            String title = FogHubDisplay.text(item, "type_text");
            if (!title.isEmpty() && kind > 0 && kind < typeNames.length) typeNames[kind] = title;
            if (title.isEmpty()) title = typeName(kind);
            FogHubOperationDate stamp = FogHubOperationDate.read(FogHubDisplay.text(item, "date_in"));
            String heading = "";
            if (i == 0 || !Objects.equals(stamp.day, previousDay)) {
                heading = stamp.day == null ? context.getString(R.string.foghub_wallet_date_unknown)
                        : stamp.heading(dayFormat);
            }
            previousDay = stamp.day;
            String note = FogHubDisplay.text(item, "description");
            long kopeks = item.optLong("value");
            String amount = (kopeks > 0 ? "+" : "") + FogHubDisplay.money(context, kopeks);
            updated.add(new Operation(item.optLong("id"), kind, heading, title, stamp.time,
                    note.equals(title) ? "" : note, amount, kopeks > 0));
        }
        if (!rows.equals(updated)) {
            rows = updated;
            notifyDataSetChanged();
        }
    }

    @Override public int getCount() { return rows.size(); }
    @Override public Operation getItem(int position) { return rows.get(position); }
    @Override public long getItemId(int position) { return getItem(position).id; }
    @Override public boolean hasStableIds() { return true; }

    @Override public View getView(int position, View view, ViewGroup parent) {
        if (view == null) {
            view = inflater.inflate(R.layout.foghub_wallet_ledger_row, parent, false);
            view.setTag(new Holder(view));
        }
        Holder holder = (Holder) view.getTag();
        Operation row = getItem(position);
        FogHubDisplay.setOptional(holder.heading, row.heading);
        holder.title.setText(row.title);
        FogHubDisplay.setOptional(holder.time, row.time);
        FogHubDisplay.setOptional(holder.note, row.note);
        holder.amount.setText(row.amount);
        holder.amount.setTextColor(row.credit ? creditColor : holder.regularColor);
        holder.icon.setImageResource(switch (row.kind) {
            case 1 -> R.drawable.ic_foghub_wallet_credit;
            case 2 -> R.drawable.ic_foghub_wallet_session;
            default -> 0;
        });
        return view;
    }

    private static final class Holder {
        final TextView heading, title, time, note, amount;
        final ImageView icon;
        final int regularColor;

        Holder(View view) {
            heading = view.findViewById(R.id.foghub_wallet_operation_day);
            title = view.findViewById(R.id.foghub_wallet_operation_title);
            time = view.findViewById(R.id.foghub_wallet_operation_time);
            note = view.findViewById(R.id.foghub_wallet_operation_note);
            amount = view.findViewById(R.id.foghub_wallet_operation_amount);
            icon = view.findViewById(R.id.foghub_wallet_operation_icon);
            regularColor = amount.getCurrentTextColor();
        }
    }
}
