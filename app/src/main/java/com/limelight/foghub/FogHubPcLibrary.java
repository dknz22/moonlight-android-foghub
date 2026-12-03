package com.limelight.foghub;

import android.content.res.Configuration;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SearchView;
import android.widget.TextView;

import com.limelight.R;

import org.json.JSONObject;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.limelight.foghub.FogHubDisplay.setOptional;

final class FogHubPcLibrary {
    final int pcId;
    private final FogHubCatalogActivity host;
    private final FogHubArtwork artwork;
    private String name, query = "", error;
    private FogHubPcGames library;
    private int anchorId, position, top, screenHeight, focusId = R.id.foghub_library_rent;
    private View screen;
    private ListView list;
    private SearchView search;
    private Games adapter;

    FogHubPcLibrary(FogHubCatalogActivity host, FogHubArtwork artwork, int pcId, String name) {
        this.host = host;
        this.artwork = artwork;
        this.pcId = pcId;
        this.name = name == null ? "" : name;
    }

    void show(boolean signedIn, Runnable rent) {
        host.setTitle(name.isEmpty() ? host.getString(R.string.foghub_pc_number, pcId) : name);
        screen = host.getLayoutInflater().inflate(R.layout.foghub_pc_library, host.content, false);
        screen.setSaveFromParentEnabled(false);
        // Keep the search editor from opening the IME when the player opens a PC by touch.
        screen.requestFocus();
        host.content.addView(screen);
        configurationChanged();

        Button action = screen.findViewById(R.id.foghub_library_rent);
        action.setText(signedIn ? R.string.foghub_library_rent : R.string.foghub_library_sign_in);
        action.setOnClickListener(v -> rent.run());
        screen.findViewById(R.id.foghub_library_schedule).setOnClickListener(v ->
                host.startActivity(FogHubBookingsActivity.forPc(host, pcId, name)));
        screen.findViewById(R.id.foghub_library_retry).setOnClickListener(v -> load());

        list = screen.findViewById(R.id.foghub_library_list);
        adapter = new Games();
        list.setClickable(false);
        list.setItemsCanFocus(false);
        list.setRecyclerListener(row -> artwork.cancel(row.findViewById(R.id.foghub_art)));
        list.setAdapter(adapter);
        search = screen.findViewById(R.id.foghub_library_search);
        FogHubCatalog.configureSearchInput(search);
        search.setQuery(query, false);
        search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override public boolean onQueryTextChange(String value) {
                if (!query.equals(value)) {
                    query = value;
                    anchorId = position = top = 0;
                    showGames();
                }
                return true;
            }

            @Override public boolean onQueryTextSubmit(String value) {
                hideKeyboard();
                if (!search.isInTouchMode()) {
                    if (adapter.getCount() > 0) list.requestFocus();
                    else action.requestFocus();
                }
                return true;
            }
        });
        if (library != null) {
            showPc();
            showGames();
        }
        if (!screen.isInTouchMode()) {
            if (focusId == R.id.foghub_library_search) search.requestFocus();
            else if (focusId == R.id.foghub_library_schedule) {
                if (library != null) {
                    View schedule = screen.findViewById(focusId);
                    (schedule.isShown() ? schedule : action).requestFocus();
                }
            } else if (focusId != R.id.foghub_library_list) action.requestFocus();
        }
        host.refresh.setAction(this::load);
        load();
    }

    void configurationChanged() {
        if (screen == null) return;
        boolean wide = host.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout panes = screen.findViewById(R.id.foghub_library_panes);
        int orientation = wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
        LinearLayout footer = screen.findViewById(R.id.foghub_library_footer);
        footer.setOrientation(orientation);
        View schedule = screen.findViewById(R.id.foghub_library_schedule);
        Button rent = screen.findViewById(R.id.foghub_library_rent);
        ((Button) schedule).setCompoundDrawablesRelativeWithIntrinsicBounds(wide ? 0 : R.drawable.ic_foghub_calendar, 0, 0, 0);
        schedule.setLayoutParams(new LinearLayout.LayoutParams(wide ? 0 : -1, -2, wide ? 1 : 0));
        LinearLayout.LayoutParams rentSize = new LinearLayout.LayoutParams(wide ? 0 : -1, -2, wide ? 1 : 0);
        if (wide) rentSize.setMarginStart(host.dp(5));
        else rentSize.topMargin = host.dp(5);
        rent.setLayoutParams(rentSize);
        footerFocus();
        panes.setOrientation(orientation);
        screen.findViewById(R.id.foghub_library_header).setLayoutParams(wide
                ? new LinearLayout.LayoutParams(0, -1, 0.4f) : new LinearLayout.LayoutParams(-1, -2));
        screen.findViewById(R.id.foghub_library_results).setLayoutParams(wide
                ? new LinearLayout.LayoutParams(0, -1, 0.6f) : new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void footerFocus() {
        boolean wide = host.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        View schedule = screen.findViewById(R.id.foghub_library_schedule);
        View rent = screen.findViewById(R.id.foghub_library_rent);
        boolean available = schedule.getVisibility() == View.VISIBLE;
        rent.setNextFocusLeftId(wide && available ? schedule.getId() : R.id.foghub_library_search);
        rent.setNextFocusUpId(!wide && available ? schedule.getId() : R.id.foghub_library_list);
        schedule.setNextFocusRightId(wide ? rent.getId() : View.NO_ID);
        screen.findViewById(R.id.foghub_library_list).setNextFocusDownId(available ? schedule.getId() : rent.getId());
    }

    private void load() {
        error = null;
        host.refresh.setBusy(true);
        showNotice();
        Map<String, String> parameters = new HashMap<>();
        parameters.put("id", String.valueOf(pcId));
        parameters.put("expand", "games");
        host.read(FogHubApi.Endpoint.PC, parameters, result -> {
            FogHubPcGames next = FogHubPcGames.read(result.optJSONObject("pc"), pcId,
                    id -> host.getString(R.string.foghub_game_number, id));
            if (next == null) {
                loadFailed(host.getString(R.string.foghub_invalid_response));
                return;
            }
            rememberPosition();
            library = next;
            host.refresh.setBusy(false);
            showPc();
            showGames();
        }, this::loadFailed);
    }

    private void loadFailed(String reason) {
        error = reason;
        host.refresh.setBusy(false);
        showNotice();
        if (screen.isFocused() && !screen.isInTouchMode()) screen.findViewById(R.id.foghub_library_retry).requestFocus();
    }

    private void showPc() {
        JSONObject pc = library.pc;
        String currentName = FogHubDisplay.text(pc, "name");
        if (!currentName.isEmpty()) {
            name = currentName;
            host.setTitle(name);
        }
        screen.findViewById(R.id.foghub_library_pc).setVisibility(View.VISIBLE);
        String label = FogHubDisplay.pcStatus(host, pc);
        String region = FogHubDisplay.text(pc, "region_name");
        String details = FogHubDisplay.details(label, region);
        TextView status = screen.findViewById(R.id.foghub_library_state);
        setOptional(status, label.isEmpty() ? region : FogHubDisplay.withPcStatusDot(host, pc, details));
        status.setContentDescription(details);
        setOptional(screen.findViewById(R.id.foghub_library_gpu), FogHubDisplay.text(pc, "gpu"));
        long price = FogHubPcFilter.price(pc);
        setOptional(screen.findViewById(R.id.foghub_library_rate), price < 0 ? null : FogHubDisplay.rate(host, price));
        JSONObject booking = pc.optJSONObject("booking");
        boolean enabled = booking != null && booking.optBoolean("enabled");
        View schedule = screen.findViewById(R.id.foghub_library_schedule);
        View rent = screen.findViewById(R.id.foghub_library_rent);
        boolean moveFocus = !enabled && schedule.isFocused();
        schedule.setVisibility(enabled ? View.VISIBLE : View.GONE);
        footerFocus();
        if (moveFocus) rent.requestFocus();
        else if (screen.isFocused() && !screen.isInTouchMode() && focusId == schedule.getId()) {
            (enabled ? schedule : rent).requestFocus();
        }
    }

    private void showGames() {
        if (library == null) return;
        adapter.rows = library.search(query);
        adapter.notifyDataSetChanged();
        int total = library.games.size();
        TextView count = screen.findViewById(R.id.foghub_library_count);
        count.setText(query.trim().isEmpty()
                ? host.getResources().getQuantityString(R.plurals.foghub_library_game_count, total, total)
                : host.getString(R.string.foghub_library_matches, adapter.getCount(), total));
        showNotice();
        if (screen.isFocused() && !screen.isInTouchMode() && focusId == R.id.foghub_library_list) {
            if (adapter.getCount() > 0) list.requestFocus();
            else screen.findViewById(R.id.foghub_library_rent).requestFocus();
        }
        if (!adapter.rows.isEmpty()) {
            int index = FogHubPcGames.position(adapter.rows, anchorId, position);
            int height = host.getResources().getConfiguration().screenHeightDp;
            list.setSelectionFromTop(index, height < screenHeight && top > 0 ? 0 : top);
        }
    }

    private void showNotice() {
        String message = error;
        if (message == null && library != null && adapter.rows.isEmpty()) {
            message = host.getString(library.games.isEmpty() ? R.string.foghub_library_empty : R.string.foghub_games_empty);
        }
        boolean loading = library == null && error == null;
        screen.findViewById(R.id.foghub_library_notice).setVisibility(loading || message != null ? View.VISIBLE : View.GONE);
        screen.findViewById(R.id.foghub_library_loading).setVisibility(loading ? View.VISIBLE : View.GONE);
        screen.findViewById(R.id.foghub_library_retry).setVisibility(error == null ? View.GONE : View.VISIBLE);
        setOptional(screen.findViewById(R.id.foghub_library_message), message);
        list.setVisibility(adapter.rows.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private final class Games extends BaseAdapter {
        List<JSONObject> rows = Collections.emptyList();

        @Override public int getCount() { return rows.size(); }
        @Override public JSONObject getItem(int position) { return rows.get(position); }
        @Override public long getItemId(int position) { return getItem(position).optInt("game_id"); }

        @Override public View getView(int position, View row, ViewGroup parent) {
            if (row == null) {
                row = host.getLayoutInflater().inflate(R.layout.foghub_library_game_row, parent, false);
            }
            JSONObject game = getItem(position);
            String title = library.title(game);
            String launcher = FogHubDisplay.text(game, "launcher_type");
            ((TextView) row.findViewById(R.id.foghub_row_name)).setText(title);
            setOptional(row.findViewById(R.id.foghub_row_details), launcher);
            row.setContentDescription(FogHubDisplay.details(title, launcher));
            ImageView image = row.findViewById(R.id.foghub_art);
            artwork.bind(image, FogHubArtwork.url(game, false), false);
            return row;
        }
    }

    private void rememberPosition() {
        if (list == null || list.getChildCount() == 0) return;
        int first = list.getFirstVisiblePosition();
        int selected = list.hasFocus() && !list.isInTouchMode() ? list.getSelectedItemPosition() : -1;
        int index = selected >= first && selected <= list.getLastVisiblePosition() ? selected : first;
        View row = list.getChildAt(index - first);
        if (row == null || index >= adapter.getCount()) return;
        position = index;
        anchorId = adapter.getItem(index).optInt("game_id");
        top = row.getTop() - list.getPaddingTop();
        screenHeight = host.getResources().getConfiguration().screenHeightDp;
    }

    private void remember() {
        if (screen == null) return;
        rememberPosition();
        if (search.hasFocus()) focusId = R.id.foghub_library_search;
        else if (list.hasFocus()) focusId = R.id.foghub_library_list;
        else if (screen.findViewById(R.id.foghub_library_schedule).isFocused()) focusId = R.id.foghub_library_schedule;
        else if (!screen.isFocused()) focusId = R.id.foghub_library_rent;
    }

    private void hideKeyboard() {
        if (!search.hasFocus()) return;
        InputMethodManager input = (InputMethodManager) host.getSystemService(FogHubCatalogActivity.INPUT_METHOD_SERVICE);
        if (input != null) input.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    void leave() {
        if (screen == null) return;
        remember();
        hideKeyboard();
        search.setOnQueryTextListener(null);
        list.setRecyclerListener(null);
        list.setAdapter(null);
        screen = null;
        list = null;
        adapter = null;
        search = null;
    }

    Bundle save() {
        remember();
        Bundle saved = new Bundle();
        saved.putInt("pc", pcId);
        saved.putString("name", FogHubCatalog.boundedText(name, FogHubCatalog.MAX_QUERY));
        saved.putString("query", FogHubCatalog.boundedText(query, FogHubCatalog.MAX_QUERY));
        saved.putInt("anchorId", anchorId);
        saved.putInt("position", position);
        saved.putInt("top", top);
        saved.putInt("screenHeight", screenHeight);
        saved.putInt("focus", focusId);
        return saved;
    }

    static FogHubPcLibrary restore(FogHubCatalogActivity host, FogHubArtwork artwork, Bundle state) {
        if (state == null || state.getInt("pc") <= 0) return null;
        FogHubPcLibrary restored = new FogHubPcLibrary(host, artwork, state.getInt("pc"), state.getString("name", ""));
        restored.query = FogHubCatalog.boundedText(state.getString("query", ""), FogHubCatalog.MAX_QUERY);
        restored.anchorId = state.getInt("anchorId");
        restored.position = state.getInt("position");
        restored.top = state.getInt("top");
        restored.screenHeight = state.getInt("screenHeight");
        restored.focusId = state.getInt("focus", R.id.foghub_library_rent);
        return restored;
    }
}
