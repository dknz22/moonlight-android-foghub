package com.limelight.foghub;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import com.limelight.R;
import com.limelight.utils.UiHelper;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import okhttp3.Call;

/** An authenticated FogHub page with one foreground request and the native account layout. */
abstract class FogHubScreenActivity extends FogHubInputActivity {
    private static final int LOGIN = 1;
    private static final String OWNER = "foghub.screen.owner", ACCOUNT = "foghub.screen.account",
            LOGGING_IN = "foghub.screen.loggingIn";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    LinearLayout fields;
    ScrollView scroll;
    private TextView status;
    private View progress;
    private FogHubRefresh refresh;
    private FogHubSession session;
    private String owner;
    private long account;
    private Runnable unobserve;
    private boolean started, loggingIn, busy;
    private volatile int generation;
    private volatile Call pending;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        UiHelper.setLocale(this);
        setContentView(contentLayout());
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        }
        session = new FogHubSession(this);
        owner = saved == null ? session.revision() : saved.getString(OWNER);
        account = saved == null ? session.accountId() : saved.getLong(ACCOUNT);
        loggingIn = saved != null && saved.getBoolean(LOGGING_IN);
        fields = findViewById(R.id.foghub_fields);
        status = findViewById(R.id.foghub_status);
        progress = findViewById(R.id.foghub_progress);
        scroll = findViewById(R.id.foghub_scroll);
        scroll.setFocusable(false);
        View content = findViewById(R.id.foghub_content);
        FogHubDisplay.fitWidth((View) content.getParent(), content);
        View surface = findViewById(R.id.foghub_scroll_surface);
        refresh = FogHubRefresh.wrap(surface == null ? scroll : surface);
        refresh.setAction(this::reload);
    }

    int contentLayout() {
        return R.layout.activity_foghub;
    }

    /** Read this screen again on return, including after a possibly interrupted write. */
    abstract void reload();

    /** This request was rejected or never sent. Its draft can be offered after sign-in. */
    abstract void unauthorized(FogHubApi.Endpoint attempted);

    @Override protected void onStart() {
        super.onStart();
        started = true;
        unobserve = session.observeRevision(this::checkOwner);
        if (isFinishing() || loggingIn || !checkOwner()) return;
        if (owner == null) signIn();
        else reload();
    }

    private boolean checkOwner() {
        if (!loggingIn && !Objects.equals(owner, session.revision())) {
            finish();
            return false;
        }
        return true;
    }

    private void signIn() {
        if (loggingIn || isFinishing()) return;
        loggingIn = true;
        cancelRequest();
        startActivityForResult(new Intent(this, FogHubActivity.class)
                .putExtra(FogHubActivity.FOR_SIGN_IN, true), LOGIN);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != LOGIN) return;
        loggingIn = false;
        String next = session.revision();
        long nextAccount = session.accountId();
        if (resultCode != RESULT_OK || next == null ||
                (owner != null && (account <= 0 || account != nextAccount))) {
            finish();
            return;
        }
        owner = next;
        account = nextAccount;
        if (started) reload();
    }

    final void request(FogHubApi.Endpoint endpoint, Map<String, String> query, JSONObject body,
                       Consumer<JSONObject> success, Consumer<IOException> failure) {
        if (!started || busy || loggingIn || isFinishing() || !checkOwner()) return;
        busy = true;
        progress.setVisibility(refresh.isRefreshing() ? View.GONE : View.VISIBLE);
        refresh.setBusy(true);
        int sequence = ++generation;
        String expected = owner;
        worker.execute(() -> {
            try {
                if (sequence != generation || !Objects.equals(expected, session.revision())) return;
                String token = session.read();
                if (token == null) {
                    deliver(sequence, () -> signInFor(endpoint));
                    return;
                }
                Call call = FogHubApi.get().call(endpoint, token, body, query);
                pending = call;
                if (sequence != generation || !Objects.equals(expected, session.revision())) {
                    call.cancel();
                    return;
                }
                JSONObject result = FogHubApi.parse(call.execute());
                deliver(sequence, () -> success.accept(result));
            } catch (IOException e) {
                if (e instanceof FogHubApi.ApiException api && api.status == 401) deliver(sequence, () -> signInFor(endpoint));
                else deliver(sequence, () -> failure.accept(e));
            } finally {
                pending = null;
            }
        });
    }

    private void signInFor(FogHubApi.Endpoint endpoint) {
        unauthorized(endpoint);
        signIn();
    }

    private void deliver(int sequence, Runnable action) {
        runOnUiThread(() -> {
            if (sequence != generation || !started || isFinishing() || !checkOwner()) return;
            idle();
            action.run();
        });
    }

    final String screenOwner() {
        return owner;
    }

    final boolean busy() {
        return busy;
    }

    final void cancelRequest() {
        generation++;
        Call call = pending;
        if (call != null) call.cancel();
        idle();
    }

    private void idle() {
        busy = false;
        progress.setVisibility(View.GONE);
        refresh.setBusy(false);
    }

    final String errorText(IOException e) {
        if (e instanceof FogHubApi.ApiException api) {
            return api.status >= 200 && api.status < 300 ? getString(R.string.foghub_invalid_response) : api.getMessage();
        }
        return getString(R.string.foghub_request_failed);
    }

    final void page(int title) {
        cancelRequest();
        setTitle(title);
        fields.removeAllViews();
        message(null);
        scroll.scrollTo(0, 0);
    }

    final void message(String text) {
        FogHubDisplay.setOptional(status, text);
    }

    final TextView note(CharSequence label) {
        TextView text = new TextView(this);
        text.setText(label);
        text.setPadding(0, dp(6), 0, dp(6));
        fields.addView(text);
        return text;
    }

    final Button button(CharSequence label, Runnable action) {
        Button button = actionButton(label, action);
        fields.addView(button);
        return button;
    }

    final Button primary(CharSequence label, Runnable action) {
        Button button = button(label, action);
        FogHubDisplay.primary(button);
        return button;
    }

    private Button actionButton(CharSequence label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            button.setForeground(getDrawable(R.drawable.foghub_button_focus_ring));
        }
        button.setOnClickListener(v -> action.run());
        return button;
    }

    final void pagination(int current, int last, IntConsumer select) {
        if (last < 2) return;
        TextView label = note(getString(R.string.foghub_history_page, current, last));
        label.setGravity(Gravity.CENTER);
        LinearLayout row = new LinearLayout(this);
        fields.addView(row);
        Button previous = actionButton(getText(R.string.foghub_history_previous), () -> select.accept(current - 1));
        Button next = actionButton(getText(R.string.foghub_history_next), () -> select.accept(current + 1));
        previous.setEnabled(current > 1);
        next.setEnabled(current < last);
        row.addView(previous, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(next, new LinearLayout.LayoutParams(0, -2, 1));
    }

    final int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    void back() {
        finish();
    }

    @Override public void onBackPressed() {
        back();
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            back();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override public boolean onPrepareOptionsMenu(Menu menu) {
        refresh.addMenu(menu);
        return super.onPrepareOptionsMenu(menu);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString(OWNER, owner);
        state.putLong(ACCOUNT, account);
        state.putBoolean(LOGGING_IN, loggingIn);
    }

    @Override protected void onStop() {
        started = false;
        unobserve.run();
        cancelRequest();
        super.onStop();
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
