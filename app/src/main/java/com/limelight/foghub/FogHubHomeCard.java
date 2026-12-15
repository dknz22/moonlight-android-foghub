package com.limelight.foghub;

import android.view.View;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager.PairState;

import org.json.JSONObject;

import java.io.IOException;

final class FogHubHomeCard {
    static final class Info {
        int state = R.string.foghub_checking_rental;
        int action = R.string.foghub_home_check;
        String gpu, cpu;
        Integer games;
        private long detailsUntil;

        void status(JSONObject page, int pcId) {
            try {
                boolean active = FogHubHistory.activeSessionForPc(page, pcId) > 0;
                state = active ? R.string.foghub_home_active : R.string.foghub_home_ended;
                action = active ? R.string.foghub_continue_pc : R.string.foghub_pair_again;
            } catch (IOException unknown) {
                state = R.string.foghub_home_unknown;
                action = R.string.foghub_home_check;
            }
        }

        boolean needsDetails(long now) {
            return now >= detailsUntil;
        }

        void details(JSONObject pc, int pcId, long now) {
            if (pc == null || pc.optLong("id") != pcId) return;
            gpu = FogHubDisplay.text(pc, "gpu");
            cpu = FogHubDisplay.text(pc, "cpu");
            if (pc.optJSONArray("games") != null) {
                games = pc.optJSONArray("games").length();
                detailsUntil = now + 60_000;
            }
        }
    }

    static void bind(View row, ComputerDetails pc, FogHubSavedPcs.Reading binding, Info info) {
        TextView name = row.findViewById(R.id.foghub_home_pc_name);
        name.setText(pc.name);
        name.setTextSize(20);
        int state, action;
        if (binding != null) {
            state = info == null ? R.string.foghub_account : info.state;
            action = info == null ? R.string.foghub_catalog_favorite_sign_in : info.action;
        } else {
            state = switch (pc.state) {
                case ONLINE -> R.string.pcview_menu_header_online;
                case OFFLINE -> R.string.pcview_menu_header_offline;
                default -> R.string.pcview_menu_header_unknown;
            };
            action = pc.state != ComputerDetails.State.ONLINE ? R.string.foghub_home_options :
                    pc.pairState == PairState.PAIRED ? R.string.pcview_menu_app_list : R.string.pcview_menu_pair_pc;
        }
        ((TextView) row.findViewById(R.id.foghub_home_state)).setText("●  " + row.getResources().getString(state));
        ((TextView) row.findViewById(R.id.foghub_home_action)).setText(action);
        TextView ping = row.findViewById(R.id.foghub_saved_ping);
        ping.setVisibility(binding == null || binding.millis < 0 ? View.GONE : View.VISIBLE);
        if (binding != null && binding.millis >= 0) {
            ping.setText(row.getResources().getString(R.string.foghub_ping_ms, binding.millis));
            ping.setContentDescription(binding.label(row.getContext()));
        }
        View specs = row.findViewById(R.id.foghub_home_specs);
        if (info == null) {
            specs.setVisibility(View.GONE);
            return;
        }
        boolean gpu = spec(specs.findViewById(R.id.foghub_home_gpu), info.gpu, R.string.foghub_home_gpu);
        boolean cpu = spec(specs.findViewById(R.id.foghub_home_cpu), info.cpu, R.string.foghub_home_cpu);
        String games = null;
        if (info.games != null) {
            int count = info.games;
            games = row.getResources().getQuantityString(R.plurals.foghub_library_game_count, count, count);
        }
        boolean library = spec(specs.findViewById(R.id.foghub_home_games), games, R.string.foghub_home_games);
        specs.setVisibility(gpu || cpu || library ? View.VISIBLE : View.GONE);
    }

    private static boolean spec(TextView field, String value, int title) {
        boolean visible = value != null && !value.isEmpty();
        field.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) {
            field.setText(value);
            field.setContentDescription(field.getResources().getString(title) + ", " + value);
        }
        return visible;
    }
}
