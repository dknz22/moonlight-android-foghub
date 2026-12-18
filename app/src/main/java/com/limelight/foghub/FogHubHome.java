package com.limelight.foghub;

import android.content.Intent;
import android.content.res.Configuration;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.widget.AbsListView;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.foghub.FogHubApi.Endpoint;
import com.limelight.nvstream.http.ComputerDetails;

import org.json.JSONObject;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import okhttp3.Call;

/** Presentation of PCs already in the Moonlight list. Never starts a rental on refresh. */
public final class FogHubHome {
    private final FogHubCatalogActivity host;
    private final FogHubSession session;
    private final FogHubUpdates updates;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Map<Integer, FogHubHomeCard.Info> cards = new HashMap<>();
    private final Runnable changed;
    private volatile int generation;
    private volatile Call pending;
    private boolean visible;
    private String owner;
    private TextView wallet;
    private CharSequence balance;
    private FogHubTabs tabs;
    private final java.util.Set<Integer> requested = new java.util.HashSet<>();
    private int restoreFocus = View.NO_ID;
    private int firstPc, topOffset;

    public FogHubHome(FogHubCatalogActivity host, Runnable changed) {
        this.host = host;
        updates = new FogHubUpdates(host);
        this.changed = changed;
        session = new FogHubSession(host);
    }

    public void attach() {
        fitHome(host.findViewById(R.id.foghub_home_header));
        tabs = host.navigation();
        host.findViewById(R.id.foghubAbout).setOnClickListener(v ->
                host.startActivity(new Intent(host, FogHubAboutActivity.class)));
        wallet = host.findViewById(R.id.foghubAccount);
        if (owner != null && owner.equals(session.revision())) {
            wallet.setText(balance == null ? host.getText(R.string.foghub_balance_title) : balance);
        }
        wallet.setOnClickListener(v -> {
            if (session.revision() == null) host.selectTab(FogHubTabs.PROFILE);
            else host.startActivity(FogHubBalanceActivity.open(host, false));
        });
    }

    private void fitHome(View view) {
        if (view.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            int edge = Math.round(32 * view.getResources().getDisplayMetrics().density);
            view.setPadding(edge, view.getPaddingTop(), edge, view.getPaddingBottom());
        } else {
            FogHubDisplay.fitWidth(view, view);
        }
    }

    public void rememberLayout() {
        View focus = host.getCurrentFocus();
        restoreFocus = focus == null ? View.NO_ID : focus.getId();
        AbsListView list = host.findViewById(R.id.fragmentView);
        if (list != null && list.getChildCount() != 0) {
            firstPc = list.hasFocus() ? list.getSelectedItemPosition() : list.getFirstVisiblePosition();
            topOffset = list.hasFocus() ? 0 : list.getChildAt(0).getTop() - list.getPaddingTop();
        }
    }

    public void attachList(AbsListView list, View empty) {
        fitHome(list);
        fitHome(empty);
        View choose = empty.findViewById(R.id.foghub_choose_cloud_pc);
        choose.setOnClickListener(v -> host.selectTab(FogHubTabs.PCS));
        list.setOnKeyListener((v, key, event) -> {
            if (key != KeyEvent.KEYCODE_DPAD_UP && key != KeyEvent.KEYCODE_DPAD_DOWN) return false;
            if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
            int current = list.getSelectedItemPosition();
            if (current < 0) return false;
            boolean down = key == KeyEvent.KEYCODE_DPAD_DOWN;
            View card = list.getSelectedView();
            // Let Android scroll within an oversized card at large font scales.
            if (card != null && card.getHeight() > list.getHeight() - list.getPaddingTop() - list.getPaddingBottom()
                    && (down ? card.getBottom() > list.getHeight() - list.getPaddingBottom()
                             : card.getTop() < list.getPaddingTop())) return false;
            int next = current + (down ? 1 : -1);
            if (next < 0) return host.findViewById(R.id.manuallyAddPc).requestFocus();
            if (next >= list.getCount()) return tabs.item(FogHubTabs.HOME).requestFocus();
            list.setSelectionFromTop(next, 0);
            return true;
        });
        if (list.getCount() > 0) list.setSelectionFromTop(Math.min(firstPc, list.getCount() - 1), topOffset);
        View previous = restoreFocus == View.NO_ID ? null : host.findViewById(restoreFocus);
        if (!empty.isInTouchMode()) {
            if (previous != null && previous.isShown()) previous.requestFocus();
            else if (empty.isShown()) choose.requestFocus();
        }
        restoreFocus = View.NO_ID;
        firstPc = topOffset = 0;
    }

    public void resume() {
        pause();
        visible = true;
        updates.resume(true);
        String current = session.revision();
        if (!TextUtils.equals(owner, current)) {
            cards.clear();
            owner = current;
            balance = null;
            wallet.setText(owner == null ? R.string.foghub_sign_in : R.string.foghub_balance_title);
        }
        requested.clear();
        Long recent = FogHubBalancePreview.shared.recent(owner);
        if (recent != null) {
            displayBalance(recent);
        } else if (owner != null) {
            read(Endpoint.ME, null, result -> {
                JSONObject user = result == null ? null : result.optJSONObject("user");
                Object value = user == null ? null : user.opt("balance");
                if (value instanceof Integer || value instanceof Long) {
                    long amount = ((Number) value).longValue();
                    FogHubBalancePreview.shared.show(owner, amount);
                    displayBalance(amount);
                }
            });
        }
        changed.run();
    }

    private void displayBalance(long amount) {
        balance = FogHubDisplay.money(host, amount);
        if (!TextUtils.equals(wallet.getText(), balance)) wallet.setText(balance);
    }

    public void pause() {
        visible = false;
        updates.pause();
        generation++;
        Call request = pending;
        if (request != null) request.cancel();
    }

    public void destroy() {
        pause();
        worker.shutdownNow();
        updates.close();
    }

    private void read(Endpoint endpoint, Map<String, String> query, Consumer<JSONObject> display) {
        int request = generation;
        worker.execute(() -> {
            if (request != generation) return;
            JSONObject result = null;
            try {
                String token = endpoint.authenticated ? session.read() : null;
                if (endpoint.authenticated && token == null) return;
                pending = FogHubApi.get().call(endpoint, token, null, query);
                if (request != generation) return;
                result = FogHubApi.parse(pending.execute());
            } catch (IOException ignored) {
                // A failed status check must never look like a completed rental.
            } finally {
                pending = null;
                JSONObject response = result;
                host.runOnUiThread(() -> {
                    if (request == generation && TextUtils.equals(owner, session.revision())) display.accept(response);
                });
            }
        });
    }

    public void bind(View row, ComputerDetails pc) {
        FogHubSavedPcs.Reading binding = FogHubSavedPcs.loadedReading(pc);
        FogHubHomeCard.Info info = null;
        if (binding != null && owner != null && visible) {
            int id = binding.pcId;
            info = cards.get(id);
            if (info == null) {
                info = new FogHubHomeCard.Info();
                cards.put(id, info);
            }
            if (requested.add(id)) load(id, info);
        }
        FogHubHomeCard.bind(row, pc, binding, info);
    }

    private void load(int id, FogHubHomeCard.Info info) {
        read(Endpoint.SESSIONS, FogHubHistory.activePcQuery(id), page -> {
            int previous = info.state;
            info.status(page, id);
            if (info.state != previous) changed.run();
        });
        if (!info.needsDetails(SystemClock.elapsedRealtime())) return;
        Map<String, String> query = new HashMap<>();
        query.put("id", Integer.toString(id));
        query.put("expand", "games");
        read(Endpoint.PC, query, result -> {
            if (result == null) return;
            info.details(result.optJSONObject("pc"), id, SystemClock.elapsedRealtime());
            changed.run();
        });
    }

    /** Return false only for ordinary local PCs, whose click belongs to Moonlight. */
    public boolean openPc(ComputerDetails pc) {
        FogHubSavedPcs.Reading binding = FogHubSavedPcs.loadedReading(pc);
        if (binding == null) return false;
        if (owner == null || !owner.equals(session.revision())) host.selectTab(FogHubTabs.PROFILE);
        else host.startActivity(FogHubCatalogActivity.forSavedPc(host, binding.pcId, owner));
        return true;
    }
}
