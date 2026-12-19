package com.limelight.foghub;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.database.sqlite.SQLiteException;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedDispatcher;

import com.limelight.AppView;
import com.limelight.R;
import com.limelight.computers.ComputerManagerService;
import com.limelight.foghub.FogHubApi.ApiException;
import com.limelight.foghub.FogHubApi.Endpoint;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.ComputerDetails.AddressTuple;
import com.limelight.utils.UiHelper;

import org.json.JSONObject;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static com.limelight.foghub.FogHubRentalViews.row;

import okhttp3.Call;

public class FogHubCatalogActivity extends FogHubInputActivity implements FogHubAccountFragment.Host {
    enum Screen {
        HOME, BROWSE, PROFILE, SIGN_IN, QUOTE, CONNECTING, UNCERTAIN, ACTIVE, APPS;

        boolean needsNewQuoteOnAccountChange() {
            return this != HOME && this != BROWSE && this != PROFILE && this != SIGN_IN;
        }
    }
    private static final int ACCOUNT = 1;
    private static final int FAVORITES = 2;
    private static final int CLOSE_RENTAL = 3;
    private static final int PICK_APPS = 4;

    LinearLayout content;
    FogHubRefresh refresh;
    private FogHubCatalog catalog;
    private FogHubTabs tabs;
    private FrameLayout tabBody, accountContainer;
    private FogHubAccountFragment account;
    private final FogHubArtwork artwork = new FogHubArtwork();
    private final CatalogPane[] panes = new CatalogPane[2];
    private int catalogTab;
    private boolean visitedCatalog;
    private FrameLayout homeContainer;
    private android.widget.Toolbar catalogBar;

    // PcView hosts all four tabs. Standalone launches only host the catalog.
    protected boolean hasHome() { return false; }
    protected final boolean showingHome() { return screen == Screen.HOME; }
    protected void homeVisibilityChanged(boolean shown) {}

    protected final void setHomeContent(View view) {
        homeContainer.removeAllViews();
        homeContainer.addView(view, -1, -1);
    }

    final FogHubTabs navigation() { return tabs; }

    private final class CatalogPane {
        final LinearLayout body = new LinearLayout(FogHubCatalogActivity.this);
        final FogHubRefresh surface = new FogHubRefresh(body, false);
        final FogHubCatalog pages;
        boolean initialized;

        CatalogPane(int tab) {
            body.setOrientation(LinearLayout.VERTICAL);
            pages = new FogHubCatalog(FogHubCatalogActivity.this, artwork, tab);
        }
    }

    private FogHubSession session;
    private Screen screen = Screen.BROWSE;
    private int pcId, gameId;
    private long activeSessionId, closedSessionId;
    private long accountId;
    private String selectionOwner, pcName;
    private CharSequence pcStatus;
    private FogHubSavedPcs.Access deviceAccess = FogHubSavedPcs.Access.FIRST;
    private boolean openingClose, confirmedNoRental, pairRecognized;
    private int checksLeft;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable recheck = () -> {
        if (screen == Screen.QUOTE) loadQuote(); else checkSession();
    };
    private final Runnable idleRentalCheck = this::checkIdleRental;
    private boolean stopped, visible, signInForStatus, bound, resumeRequested, missingPairing;
    private boolean retryHostWhenActive;
    private boolean rentalMayHaveChanged;
    private Runnable stopObserving;
    private Boolean useBonus;
    private JSONObject quote;
    private String bearer;
    private AddressTuple authorizedAddress;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile int generation;
    private volatile Call reading;
    private FogHubConnection connection;

    public static Intent forComputers(Context context) {
        return new Intent(context, FogHubCatalogActivity.class).putExtra(FogHubActivity.SELECTED_TAB, FogHubTabs.PCS);
    }

    static Intent forSession(Context context, int pcId, int gameId, long sessionId, boolean active, String owner) {
        return new Intent(context, FogHubCatalogActivity.class)
                .putExtra("pc", pcId).putExtra("game", gameId).putExtra("session", sessionId)
                .putExtra("active", active).putExtra("owner", owner);
    }

    static Intent forSavedPc(Context context, int pcId, String owner) {
        return new Intent(context, FogHubCatalogActivity.class).putExtra("pc", pcId)
                .putExtra("savedPc", true).putExtra("owner", owner);
    }

    private boolean fromPcShortcut() {
        return !hasHome() && (getIntent().getLongExtra("session", 0) > 0 || getIntent().getBooleanExtra("savedPc", false));
    }

    private boolean sameShortcutOwner() {
        if (!fromPcShortcut()) return true;
        String owner = getIntent().getStringExtra("owner");
        if (owner != null && owner.equals(session.revision())) return true;
        cancelRead();
        releaseConnection();
        content.removeAllViews();
        finish();
        return false;
    }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        UiHelper.setLocale(this);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::navigateBack);
        }
        LinearLayout root = new LinearLayout(this);
        root.setFitsSystemWindows(!hasHome());
        root.setOrientation(LinearLayout.VERTICAL);
        tabs = new FogHubTabs(this, this::selectTab);
        tabBody = new FrameLayout(this);
        if (hasHome()) {
            catalogBar = new android.widget.Toolbar(this);
            catalogBar.setTitleTextColor(android.graphics.Color.WHITE);
            root.addView(catalogBar, -1, -2);
            setActionBar(catalogBar);
            getActionBar().setDisplayHomeAsUpEnabled(true);
            homeContainer = new FrameLayout(this);
            tabBody.addView(homeContainer, -1, -1);
            UiHelper.applyStatusBarPadding(root);
        }
        root.addView(tabBody, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(tabs, -1, -2);
        accountContainer = new FrameLayout(this);
        accountContainer.setId(R.id.foghub_account_container);
        accountContainer.setVisibility(View.GONE);
        tabBody.addView(accountContainer, -1, -1);
        setContentView(root);
        session = new FogHubSession(this);
        int initialTab = hasHome() ? FogHubTabs.HOME : getIntent().getIntExtra(FogHubActivity.SELECTED_TAB, FogHubTabs.GAMES);
        catalogTab = initialTab == FogHubTabs.PCS ? FogHubTabs.PCS : FogHubTabs.GAMES;
        if (saved != null) {
            screen = Screen.valueOf(saved.getString("screen", Screen.BROWSE.name()));
            visitedCatalog = saved.getBoolean("visitedCatalog");
            restorePanes(saved);
        }
        if (hasHome()) {
            if (saved == null) screen = Screen.HOME;
            homeContainer.setVisibility(showingHome() ? View.VISIBLE : View.GONE);
            catalogBar.setVisibility(showingHome() ? View.GONE : View.VISIBLE);
        }
        if (!showingHome()) attachCatalog(catalogTab);
        account = (FogHubAccountFragment) getFragmentManager().findFragmentById(R.id.foghub_account_container);
        if (account != null) account.setTabVisible(screen == Screen.PROFILE);
        stopObserving = session.observeRevision(() -> {
            if (!sameShortcutOwner()) return;
            if (panes[FogHubTabs.GAMES] != null) panes[FogHubTabs.GAMES].pages.gameAccountChanged();
            if (panes[FogHubTabs.PCS] != null) panes[FogHubTabs.PCS].pages.favoriteAccountChanged();
            if (selectionOwner != null && !TextUtils.equals(selectionOwner, session.revision())
                    && screen.needsNewQuoteOnAccountChange()) {
                cancelRead();
                releaseConnection();
                clearSelection();
                screen = Screen.QUOTE;
                if (visible) loadQuote();
            }
        });
        if (showingHome()) {
            tabs.select(FogHubTabs.HOME);
            return;
        }
        if (!sameShortcutOwner()) return;
        if (saved == null) {
            if (fromPcShortcut()) {
                pcId = getIntent().getIntExtra("pc", 0);
                gameId = getIntent().getIntExtra("game", 0);
                activeSessionId = getIntent().getBooleanExtra("active", false) ? getIntent().getLongExtra("session", 0) : 0;
                loadQuote();
            } else if (initialTab == FogHubTabs.PROFILE) showProfile();
            else showCatalog(catalogTab);
            return;
        }
        if (screen == Screen.PROFILE) showProfile();
        else if (screen == Screen.BROWSE) showCatalog(catalogTab);
        else tabs.setVisibility(View.GONE);
        pcId = saved.getInt("pc");
        gameId = saved.getInt("game");
        activeSessionId = saved.getLong("activeSession");
        selectionOwner = saved.getString("selectionOwner");
        closedSessionId = saved.getLong("closedSession");
        openingClose = saved.getBoolean("openingClose");
        if (saved.getBoolean("rentalChanged")) markRentalChanged();
        if (saved.containsKey("useBonus")) useBonus = saved.getBoolean("useBonus");
        missingPairing = saved.getBoolean("missingPairing");
        pairRecognized = saved.getBoolean("pairRecognized");
        signInForStatus = saved.getBoolean("signInForStatus");
        if (!fromPcShortcut() && !TextUtils.equals(selectionOwner, session.revision())) {
            clearSelection();
            if (screen.needsNewQuoteOnAccountChange()) screen = Screen.QUOTE;
        }
        if (!openingClose && (screen == Screen.QUOTE || screen == Screen.ACTIVE)) loadQuote();
        if (screen == Screen.CONNECTING || screen == Screen.UNCERTAIN) beginRecovery();
    }

    int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    boolean signedIn() {
        return session.revision() != null;
    }

    private void restorePanes(Bundle state) {
        Bundle legacy = state.getBundle("catalog");
        if (legacy != null) {
            // Older versions saved both catalogs in one bundle and tracked only the visible page.
            catalogTab = legacy.getString("page", "").startsWith("PC") && legacy.getInt("gameId") == 0
                    ? FogHubTabs.PCS : FogHubTabs.GAMES;
            restorePane(catalogTab, legacy);
            int otherTab = catalogTab == FogHubTabs.GAMES ? FogHubTabs.PCS : FogHubTabs.GAMES;
            if (otherTab == FogHubTabs.GAMES || legacy.getInt("pcScope") == 0) {
                Bundle other = new Bundle(legacy);
                other.putString("page", otherTab == FogHubTabs.GAMES ? "GAMES" : "PCS");
                other.putInt("gameId", 0);
                other.putBoolean("regionOpen", false);
                other.remove("filterDraft");
                restorePane(otherTab, other);
            }
        } else {
            catalogTab = state.getInt("catalogTab") == FogHubTabs.PCS ? FogHubTabs.PCS : FogHubTabs.GAMES;
            if (!state.containsKey("gamesOwner") || TextUtils.equals(state.getString("gamesOwner"), session.revision())) {
                restorePane(FogHubTabs.GAMES, state.getBundle("gamesTab"));
            }
            restorePane(FogHubTabs.PCS, state.getBundle("pcsTab"));
        }
    }

    private void restorePane(int tab, Bundle saved) {
        if (saved == null) return;
        CatalogPane pane = panes[tab] = new CatalogPane(tab);
        pane.pages.restore(saved);
        pane.initialized = true;
    }

    private void attachCatalog(int tab) {
        CatalogPane pane = panes[tab];
        if (pane == null) pane = panes[tab] = new CatalogPane(tab);
        if (refresh != null && refresh != pane.surface) tabBody.removeView(refresh);
        catalogTab = tab;
        catalog = pane.pages;
        content = pane.body;
        refresh = pane.surface;
        if (refresh.getParent() == null) tabBody.addView(refresh, -1, -1);
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        return tabs != null && tabs.handleShoulder(event) || super.dispatchKeyEvent(event);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (hasHome() && FogHubSessionsActivity.RETURN_AFTER_CLOSE.equals(intent.getAction())) {
            invalidatePc(intent.getIntExtra(FogHubActivity.CHANGED_PC, 0));
            if (!showingHome()) returnHome();
        }
    }

    private void returnHome() {
        if (!hasHome()) {
            finish();
            return;
        }
        if (screen == Screen.BROWSE) catalog.suspendTab();
        if (account != null) account.setTabVisible(false);
        accountContainer.setVisibility(View.GONE);
        if (refresh != null) tabBody.removeView(refresh);
        screen = Screen.HOME;
        visitedCatalog = false;
        catalogBar.setVisibility(View.GONE);
        homeContainer.setVisibility(View.VISIBLE);
        tabs.setVisibility(View.VISIBLE);
        tabs.select(FogHubTabs.HOME);
        if (!tabs.isInTouchMode()) tabs.item(FogHubTabs.HOME).requestFocus();
        invalidateOptionsMenu();
        homeVisibilityChanged(true);
    }

    final void selectTab(int tab) {
        if (showingHome()) {
            if (tab == FogHubTabs.HOME) return;
            homeVisibilityChanged(false);
            homeContainer.setVisibility(View.GONE);
            catalogBar.setVisibility(View.VISIBLE);
            if (tab == FogHubTabs.PROFILE) {
                if (refresh == null) attachCatalog(catalogTab);
                showProfile();
            } else showCatalog(tab);
            return;
        }
        if (tab == FogHubTabs.HOME) {
            returnHome();
            return;
        }
        if (screen != Screen.BROWSE && screen != Screen.PROFILE) return;
        if (tab == (screen == Screen.PROFILE ? FogHubTabs.PROFILE : catalogTab)) return;
        if (screen == Screen.BROWSE) catalog.suspendTab();
        if (tab == FogHubTabs.PROFILE) showProfile();
        else showCatalog(tab);
    }

    private void showCatalog(int tab) {
        visitedCatalog = true;
        screen = Screen.BROWSE;
        if (accountContainer.getVisibility() == View.VISIBLE) {
            if (account != null) account.setTabVisible(false);
            accountContainer.setVisibility(View.GONE);
        }
        attachCatalog(tab);
        setTitle(R.string.foghub_name);
        tabs.setVisibility(View.VISIBLE);
        tabs.select(tab);
        if (!tabs.isInTouchMode()) tabs.item(tab).requestFocus();
        panes[tab].initialized = true;
        catalog.resumeTab();
        invalidateOptionsMenu();
    }

    private void showProfile() {
        screen = Screen.PROFILE;
        tabBody.removeView(refresh);
        tabs.select(FogHubTabs.PROFILE);
        if (!tabs.isInTouchMode()) tabs.item(FogHubTabs.PROFILE).requestFocus();
        accountContainer.setVisibility(View.VISIBLE);
        if (account == null) {
            account = new FogHubAccountFragment();
            getFragmentManager().beginTransaction().add(R.id.foghub_account_container, account).commit();
        }
        if (account.isRoot()) accountPageChanged(R.string.foghub_name, true);
        account.setTabVisible(true);
    }

    @Override public void accountPageChanged(int title, boolean root) {
        if (screen != Screen.PROFILE) return;
        setTitle(root ? R.string.foghub_name : title);
        boolean returningToTabs = root && tabs.getVisibility() != View.VISIBLE;
        tabs.setVisibility(root ? View.VISIBLE : View.GONE);
        if (returningToTabs && !tabs.isInTouchMode()) tabs.item(FogHubTabs.PROFILE).requestFocus();
        invalidateOptionsMenu();
    }

    @Override public void accountPcsChanged(int[] ids) {
        if (ids != null) for (int id : ids) invalidatePc(id);
    }

    private void invalidatePc(int pc) {
        if (pc <= 0) return;
        FogHubBalancePreview.shared.clear();
        for (CatalogPane pane : panes) {
            if (pane != null) pane.pages.invalidatePc(pc);
        }
    }

    private void refreshFavorites() {
        for (CatalogPane pane : panes) {
            if (pane != null) pane.pages.refreshFavorites();
        }
    }

    View catalogPage(int title, boolean root, boolean gamesTab) {
        screen = Screen.BROWSE;
        setTitle(root ? R.string.foghub_name : title);
        int tab = gamesTab ? FogHubTabs.GAMES : FogHubTabs.PCS;
        tabs.select(tab);
        tabs.setVisibility(root ? View.VISIBLE : View.GONE);
        content.removeAllViews();
        View activeTab = root ? tabs.item(tab) : null;
        if (activeTab != null && !activeTab.isInTouchMode()) activeTab.requestFocus();
        return activeTab;
    }

    void read(Endpoint endpoint, Map<String, String> query, Consumer<JSONObject> done, Consumer<String> error) {
        fetch(endpoint, query, (data, token) -> done.accept(data), error);
    }

    void signInForFavorites() {
        startActivityForResult(new Intent(this, FogHubActivity.class)
                .putExtra(FogHubActivity.FOR_SIGN_IN, true), FAVORITES);
    }

    // Writes must survive navigation away from the card. Serialize them with subsequent catalog reads.
    void setGameFavorite(int id, boolean save, Consumer<Integer> completed) {
        String owner = session.revision();
        worker.execute(() -> {
            int message = R.string.foghub_game_favorite_error;
            try {
                String token = session.read();
                if (!TextUtils.equals(owner, session.revision())) return;
                if (token == null) message = R.string.foghub_game_favorites_guest;
                else {
                    JSONObject result = FogHubApi.parse(FogHubApi.get().call(Endpoint.SET_GAME_FAVORITE,
                            token, FogHubFavorite.gameBody(id, save)).execute());
                    if (result.optBoolean("is_favorite") == save) message = 0;
                }
            } catch (IOException failure) {
                if (failure instanceof ApiException api && api.status == 401) {
                    message = R.string.foghub_game_favorites_guest;
                }
            }
            int result = message;
            runOnUiThread(() -> {
                if (!isFinishing() && !isDestroyed() && TextUtils.equals(owner, session.revision())) {
                    completed.accept(result);
                }
            });
        });
    }

    <T> void compute(Endpoint scope, Supplier<T> work, Consumer<T> done) {
        cancelRead();
        int request = generation;
        Consumer<Runnable> finish = catalogResult(request, scope);
        worker.execute(() -> {
            if (request != generation) return;
            T result = work.get();
            finish.accept(() -> done.accept(result));
        });
    }

    private Consumer<Runnable> catalogResult(int request, Endpoint scope) {
        if (!scope.acceptsBearer()) return action -> deliver(request, action);
        String owner = session.revision();
        return action -> deliver(request, () -> {
            if (TextUtils.equals(owner, session.revision())) action.run();
        });
    }

    private void fetch(Endpoint endpoint, Map<String, String> query, BiConsumer<JSONObject, String> done,
                       Consumer<String> error) {
        cancelRead();
        int request = generation;
        boolean favorites = endpoint == Endpoint.FAVORITE_PCS;
        Consumer<Runnable> finish = catalogResult(request, endpoint);
        Runnable login = favorites ? () -> catalog.favoriteSignIn(this::signInForFavorites)
                : endpoint == Endpoint.FAVORITE_GAMES ? catalog::gameFavoriteSignIn : this::signIn;
        worker.execute(() -> {
            Call call = null;
            try {
                String token = endpoint.acceptsBearer() ? session.read() : null;
                if (endpoint.authenticated && token == null) {
                    finish.accept(login);
                    return;
                }
                call = FogHubApi.get().call(endpoint, token, null, query);
                reading = call;
                if (request != generation) return;
                JSONObject result = FogHubApi.parse(call.execute());
                finish.accept(() -> done.accept(result, token));
            } catch (IOException failure) {
                if (endpoint.authenticated && failure instanceof ApiException && ((ApiException) failure).status == 401) {
                    finish.accept(login);
                } else {
                    String message = failure instanceof ApiException ? apiError((ApiException) failure)
                            : getString(call == null ? R.string.foghub_storage_error : R.string.foghub_request_failed);
                    finish.accept(() -> error.accept(message));
                }
            } finally {
                if (reading == call) reading = null;
            }
        });
    }

    private void deliver(int request, Runnable action) {
        runOnUiThread(() -> {
            if (request == generation && !isFinishing() && !isDestroyed() && sameShortcutOwner()) action.run();
        });
    }

    void cancelRead() {
        generation++;
        Call call = reading;
        if (call != null) call.cancel();
    }

    void playInfo(int pc, int game) {
        catalog.leave();
        pcId = pc;
        gameId = game;
        clearSelection();
        loadQuote();
    }

    private void clearSelection() {
        cancelRecheck();
        selectionOwner = null;
        activeSessionId = 0;
        accountId = 0;
        authorizedAddress = null;
        useBonus = null;
        pcName = null;
        pcStatus = null;
        deviceAccess = FogHubSavedPcs.Access.FIRST;
        closedSessionId = 0;
        missingPairing = openingClose = confirmedNoRental = pairRecognized = false;
        retryHostWhenActive = false;
        quote = null;
        bearer = null;
    }

    void openFavorite(int pc, String name) {
        if ((screen == Screen.BROWSE || screen == Screen.QUOTE) && sameShortcutOwner()) {
            startActivityForResult(FogHubFavoriteActivity.forPc(this, pc, name), FAVORITES);
        }
    }

    private void loadQuote() {
        if (!sameShortcutOwner()) return;
        cancelRecheck();
        if (bound) releaseConnection();
        confirmedNoRental = false;
        selectionOwner = session.revision();
        boolean keep = refresh.isRefreshing() && screen == Screen.QUOTE && quote != null;
        screen = activeSessionId > 0 ? Screen.ACTIVE : Screen.QUOTE;
        if (waitForResume()) return;
        if (!keep) {
            quote = null;
            bearer = null;
            connectionPage();
            busy(screen == Screen.QUOTE && closedSessionId > 0 ? getString(R.string.foghub_sync_closed) : null);
        } else refresh.setBusy(true);
        withAccount(this::locateRental, this::quoteError);
    }

    private void withAccount(Runnable ready, Consumer<String> error) {
        accountId = session.accountId();
        if (accountId > 0) { ready.run(); return; }
        // A beta.1 sign-in contained only the token. Resolve its stable account ID once.
        fetch(Endpoint.ME, null, (profile, token) -> {
            accountId = profile.optJSONObject("user").optLong("id");
            if (accountId <= 0) { error.accept(getString(R.string.foghub_invalid_response)); return; }
            session.rememberAccount(selectionOwner, accountId);
            ready.run();
        }, error);
    }

    private void locateRental() {
        if (activeSessionId > 0) { checkSession(); return; }
        read(Endpoint.SESSIONS, FogHubHistory.activePcQuery(pcId), page -> {
            try {
                activeSessionId = FogHubHistory.activeSessionForPc(page, pcId);
            } catch (IOException invalid) {
                quoteError(getString(R.string.foghub_invalid_response));
                return;
            }
            if (activeSessionId > 0 && activeSessionId == closedSessionId) {
                activeSessionId = 0;
                quote = null;
                quoteError(getString(R.string.foghub_sync_closed));
                scheduleRecheck();
            } else if (activeSessionId > 0) checkSession();
            else {
                confirmedNoRental = true;
                bindManager();
            }
        }, this::quoteError);
    }

    private Map<String, String> quoteQuery(int game, boolean resume) {
        Map<String, String> query = new HashMap<>();
        query.put("id", Integer.toString(pcId));
        if (game > 0) query.put("gameId", Integer.toString(game));
        query.put("resume", resume ? "1" : "0");
        return query;
    }

    private void fetchQuote() {
        fetch(Endpoint.PLAY_INFO, quoteQuery(gameId, deviceAccess == FogHubSavedPcs.Access.RESUME && !missingPairing),
                (data, token) -> showQuote(data, token, false), error ->
                read(Endpoint.PC, pcQuery(), data -> {
                    JSONObject currentPc = data.optJSONObject("pc");
                    if (quote != null && currentPc.optInt("id") == pcId && currentPc.has("status") &&
                            currentPc.optInt("status") != quote.optJSONObject("pc").optInt("status")) quote = null;
                    updatePc(currentPc);
                    boolean busy = currentPc.optInt("id") == pcId && currentPc.optInt("status") == 5;
                    if (busy) quote = null;
                    quoteError(busy ? getString(R.string.foghub_pc_already_busy) : error);
                }, ignored -> quoteError(error)));
    }

    private void signIn() {
        signInForStatus = screen == Screen.UNCERTAIN;
        screen = Screen.SIGN_IN;
        startActivityForResult(new Intent(this, FogHubActivity.class).putExtra(FogHubActivity.FOR_SIGN_IN, true), ACCOUNT);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (data != null) {
            int changed = data.getIntExtra(FogHubActivity.CHANGED_PC, 0);
            invalidatePc(changed);
            int[] others = data.getIntArrayExtra(FogHubActivity.CHANGED_PCS);
            if (others != null) for (int pc : others) if (pc != changed) invalidatePc(pc);
        }
        if (request == CLOSE_RENTAL) {
            openingClose = false;
            if (sameShortcutOwner() && TextUtils.equals(selectionOwner, session.revision())) {
                if (result == RESULT_OK && data != null && activeSessionId > 0 &&
                        data.getLongExtra(FogHubSessionsActivity.CLOSED_SESSION, 0) == activeSessionId) {
                    rentalClosed(activeSessionId);
                } else if (!stopped) loadQuote();
            }
            return;
        }
        if (request == PICK_APPS) {
            if (showingHome()) return;
            screen = Screen.BROWSE;
            if (!stopped) catalog.showCurrent();
            return;
        }
        if (request == FAVORITES) {
            if (result == RESULT_OK && sameShortcutOwner()) refreshFavorites();
            return;
        }
        if (request != ACCOUNT) return;
        if (!sameShortcutOwner()) return;
        if (screen == Screen.SIGN_IN && result == RESULT_OK) {
            boolean same = TextUtils.equals(selectionOwner, session.revision());
            if (!same) clearSelection();
            screen = signInForStatus && same ? Screen.UNCERTAIN : Screen.QUOTE;
            if (!stopped) {
                if (screen == Screen.UNCERTAIN) beginRecovery();
                else loadQuote();
            }
        } else if (fromPcShortcut()) finish();
        else {
            catalog.showCurrent();
        }
    }

    private void connectionPage() {
        setTitle(R.string.foghub_connection);
        tabs.setVisibility(View.GONE);
        refresh.setAction(null);
        View focus = getCurrentFocus();
        if (focus != null) {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
        content.removeAllViews();
    }

    private Map<String, String> pcQuery() {
        return Collections.singletonMap("id", Integer.toString(pcId));
    }

    private void updatePc(JSONObject pc) {
        if (pc == null || pc.optInt("id") != pcId) return;
        pcName = FogHubDisplay.text(pc, "name");
        String status = FogHubDisplay.pcStatus(this, pc);
        pcStatus = status.isEmpty() ? null : FogHubDisplay.withPcStatusDot(this, pc, status);
    }

    private String selectedName() {
        return TextUtils.isEmpty(pcName) ? getString(R.string.foghub_pc_number, pcId) : pcName;
    }

    private void showQuote(JSONObject data, String token, boolean changed) {
        ScrollView previous = content.findViewById(R.id.foghub_quote_scroll);
        View focused = content.findFocus();
        int focusId = previous == null ? R.id.foghub_pc_bookmark : focused == null ? View.NO_ID : focused.getId();
        int offset = previous != null && refresh.isRefreshing() ? previous.getScrollY() : 0;
        JSONObject pc = data.optJSONObject("pc");
        JSONObject gameInfo = data.optJSONObject("game");
        try {
            int quotedGame = data.optInt("game_id");
            if (pc == null || pc.optInt("id") != pcId || (gameId > 0 && quotedGame != gameId)
                    || (gameInfo != null && !gameInfo.isNull("game_id") && gameInfo.optInt("game_id") != quotedGame)) {
                throw new IOException();
            }
            authorizedAddress = FogHubConnection.parseAddress(data.optString("url_moonlight"));
        } catch (IOException invalid) {
            quoteError(getString(R.string.foghub_invalid_response));
            return;
        }
        updatePc(pc);
        if (pc.optInt("status") == 5) {
            quote = null;
            quoteError(getString(R.string.foghub_pc_already_busy));
            return;
        }
        screen = Screen.QUOTE;
        quote = data;
        bearer = token;
        connectionPage();
        View panel = getLayoutInflater().inflate(R.layout.foghub_quote, content, false);
        setTitle(R.string.foghub_feature_terms);
        FogHubDisplay.fitWidth(panel, panel, 920);
        content.addView(panel);
        LinearLayout body = panel.findViewById(R.id.foghub_quote_body);
        FogHubSavedPcs.Access action = missingPairing ? FogHubSavedPcs.Access.AGAIN :
                deviceAccess.forQuote(data.optBoolean("resume"), data.optBoolean("requires_pin"));
        boolean canResume = action == FogHubSavedPcs.Access.RESUME;
        boolean existingPair = pairRecognized;
        pairRecognized = false;
        if (changed || existingPair) {
            TextView warning = body.findViewById(R.id.foghub_quote_warning);
            warning.setText(changed ? R.string.foghub_quote_changed :
                    canResume ? R.string.foghub_pair_still_valid : R.string.foghub_wait_pair_reset);
            warning.setVisibility(View.VISIBLE);
        }
        String rate = FogHubDisplay.rate(this, data.optLong("price"));
        FogHubRentalViews.features(body, pc);
        String details = FogHubDisplay.text(pc, "region_name");
        CharSequence subtitle = pcStatus == null ? details : details.isEmpty() ? pcStatus : TextUtils.concat(pcStatus, " · ", details);
        FogHubRentalViews.heading(body.findViewById(R.id.foghub_quote_heading), selectedName(),
                subtitle, rate, () -> openFavorite(pcId, selectedName()));
        TextView balance = body.findViewById(R.id.foghub_quote_balance);
        balance.setText(getString(R.string.foghub_balance, FogHubDisplay.money(this, data.optLong("balance"))));
        body.findViewById(R.id.foghub_quote_top_up).setOnClickListener(v ->
                startActivity(FogHubBalanceActivity.open(this, true)));
        LinearLayout rows = body.findViewById(R.id.foghub_quote_rows);
        rentalState(rows);
        if (fromPcShortcut()) {
            TextView terms = panel.findViewById(R.id.foghub_rental_terms);
            terms.setText(getString(R.string.foghub_new_rental, rate));
            terms.setVisibility(View.VISIBLE);
        }
        if (gameId > 0) {
            String game = FogHubDisplay.text(gameInfo, "name");
            row(rows, R.drawable.ic_foghub_wallet_session, R.string.foghub_quote_game,
                    game.isEmpty() ? getString(R.string.foghub_game_number, gameId) : game);
            row(rows, R.drawable.ic_foghub_open_in_new, R.string.foghub_launcher, FogHubDisplay.launcher(gameInfo, gameId));
        }
        row(rows, R.drawable.ic_foghub_ping, R.string.foghub_ping_label, FogHubDisplay.ping(this, pc));
        row(rows, R.drawable.ic_foghub_rating, R.string.foghub_rating_label, FogHubDisplay.rating(this, pc, "rating_total"));
        row(rows, R.drawable.ic_foghub_rating, R.string.foghub_hardware_rating, FogHubDisplay.rating(this, pc, "rating_hardware"));
        if (canResume) body.findViewById(R.id.foghub_saved_pairing).setVisibility(View.VISIBLE);
        Button button = panel.findViewById(R.id.foghub_connect_button);
        ScrollView scroll = panel.findViewById(R.id.foghub_quote_scroll);
        int minutes = data.optInt("bonus_minutes");
        if (minutes > 0) {
            RadioGroup choices = body.findViewById(R.id.foghub_bonus_choices);
            RadioButton spend = choices.findViewById(R.id.foghub_bonus_spend);
            spend.setText(getString(R.string.foghub_spend_minutes, minutes));
            bindBonusNavigation(spend, button, scroll);
            choices.check((useBonus != null ? useBonus : data.optBoolean("use_bonus"))
                    ? R.id.foghub_bonus_spend : R.id.foghub_bonus_earn);
            choices.setOnCheckedChangeListener((group, id) -> useBonus = id == R.id.foghub_bonus_spend);
            choices.setVisibility(View.VISIBLE);
        } else {
            if (useBonus != null || data.optBoolean("use_bonus")) useBonus = false;
            if (!data.isNull("bonus_minutes")) {
                row(rows, R.drawable.ic_foghub_profile_history, R.string.foghub_quote_bonus, String.valueOf(minutes));
            }
        }
        if (data.optBoolean("insecure")) FogHubRentalViews.notice(body, getString(R.string.foghub_quote_insecure));
        button.setOnClickListener(v -> connect(canResume));
        if (canResume) {
            button.setText(R.string.foghub_continue_pc);
            if (!existingPair) {
                Button pairAgain = panel.findViewById(R.id.foghub_pair_again);
                pairAgain.setVisibility(View.VISIBLE);
                pairAgain.setOnClickListener(v -> connect(false));
            }
        } else if (existingPair) {
            button.setText(R.string.foghub_refresh_page);
            button.setOnClickListener(v -> loadQuote());
        } else if (action == FogHubSavedPcs.Access.AGAIN) {
            button.setText(R.string.foghub_pair_again);
        }
        if (offset > 0) scroll.post(() -> scroll.scrollTo(0, offset));
        View target = focusId == View.NO_ID ? null : panel.findViewById(focusId);
        if (target != null && target.isShown() && !target.isInTouchMode()) target.requestFocus();
        refresh.setAction(this::loadQuote);
    }

    private static void bindBonusNavigation(RadioButton spend, Button connect, ScrollView details) {
        // The action sits outside the ScrollView. Further Down presses can still scroll the terms.
        View.OnKeyListener down = (view, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_DPAD_DOWN || event.getAction() != KeyEvent.ACTION_DOWN
                    || !event.hasNoModifiers()) return false;
            if (view == spend) return connect.isEnabled() && connect.requestFocus(View.FOCUS_DOWN);
            if (!details.canScrollVertically(1)) return false;
            details.smoothScrollBy(0, details.getMaxScrollAmount());
            return true;
        };
        spend.setOnKeyListener(down);
        connect.setOnKeyListener(down);
    }

    private void rentalState(LinearLayout rows) {
        if (activeSessionId > 0 || closedSessionId > 0 || confirmedNoRental) {
            int state = activeSessionId > 0 ? R.string.foghub_history_active :
                    closedSessionId > 0 ? R.string.foghub_history_completed : R.string.foghub_no_rental;
            row(rows, R.drawable.ic_foghub_calendar, R.string.foghub_your_rental, getString(state));
        }
    }

    private LinearLayout connectionStatusBody() {
        LinearLayout body = FogHubDisplay.sheet(content);
        if (pcId > 0) {
            View heading = getLayoutInflater().inflate(R.layout.foghub_rental_heading, body, false);
            FogHubRentalViews.heading(heading, selectedName(), pcStatus, null, null);
            body.addView(heading);
            if (activeSessionId > 0 || closedSessionId > 0 || confirmedNoRental) {
                rentalState(FogHubRentalViews.group(body));
            }
        }
        return body;
    }

    private void busy(String message) {
        LinearLayout body = connectionStatusBody();
        ProgressBar progress = new ProgressBar(this);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(36), dp(36));
        params.topMargin = dp(18);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        body.addView(progress, params);
        if (message != null) {
            TextView status = new TextView(this);
            status.setText(message);
            status.setTextSize(16);
            status.setGravity(Gravity.CENTER);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            status.setPadding(0, dp(12), 0, 0);
            body.addView(status);
        }
    }

    private String apiError(ApiException e) {
        return e.status >= 200 && e.status < 300 ? getString(R.string.foghub_invalid_response) : e.getMessage();
    }

    private LinearLayout message(String text, int label, Runnable action) {
        connectionPage();
        LinearLayout body = connectionStatusBody();
        TextView feedback = FogHubRentalViews.notice(body, text);
        if (screen == Screen.QUOTE) {
            feedback.setBackground(null);
            feedback.setTextColor(getResources().getColor(R.color.foghub_wallet_amber));
            feedback.setPadding(dp(4), dp(8), dp(4), dp(8));
        }
        Button button = FogHubRentalViews.primary(body, label, action);
        if (!button.isInTouchMode()) button.requestFocus();
        return body;
    }

    private void quoteError(String text) {
        screen = Screen.QUOTE;
        if (quote != null && refresh.isRefreshing()) {
            refresh.setAction(this::loadQuote);
            Toast.makeText(this, text, Toast.LENGTH_LONG).show();
            return;
        }
        quote = null;
        bearer = null;
        message(text, R.string.foghub_retry, this::loadQuote);
        refresh.setAction(this::loadQuote);
    }

    private void connect(boolean resume) {
        if (screen != Screen.QUOTE || quote == null || bearer == null || refresh.isRefreshing() ||
                !sameShortcutOwner() || !TextUtils.equals(selectionOwner, session.revision())) return;
        cancelRead();
        screen = Screen.CONNECTING;
        resumeRequested = resume;
        connectionPage();
        busy(getString(resume ? R.string.foghub_restoring : R.string.foghub_connecting));
        connection = new FogHubConnection(getApplicationContext(), accountId);
        bindManager();
    }

    private void bindManager() {
        if (bound) return;
        bound = bindService(new Intent(this, ComputerManagerService.class), manager, BIND_AUTO_CREATE);
        if (bound) return;
        releaseConnection();
        if (screen == Screen.ACTIVE) activeError(getString(R.string.foghub_host_failed));
        else quoteError(getString(R.string.foghub_host_failed));
    }

    private final ServiceConnection manager = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            ComputerManagerService.ComputerManagerBinder pcs = (ComputerManagerService.ComputerManagerBinder) binder;
            int selectedPc = pcId;
            long selectedAccount = accountId;
            if (screen == Screen.QUOTE && bound) {
                int request = generation;
                worker.execute(() -> {
                    if (request != generation) return;
                    FogHubSavedPcs.Access access;
                    try {
                        access = FogHubSavedPcs.get(FogHubCatalogActivity.this)
                                .access(FogHubCatalogActivity.this, pcs, selectedAccount, selectedPc, false);
                    } catch (SQLiteException unavailable) {
                        deliver(request, () -> { unbindManager(); quoteError(getString(R.string.foghub_storage_error)); });
                        return;
                    }
                    deliver(request, () -> {
                        unbindManager();
                        deviceAccess = access;
                        fetchQuote();
                    });
                });
                return;
            }
            FogHubConnection task = connection;
            if (task == null) return;
            if (screen == Screen.ACTIVE && bound) {
                int request = generation;
                AddressTuple address = authorizedAddress;
                long sessionId = activeSessionId;
                String token = bearer;
                worker.execute(() -> {
                    try {
                        FogHubSavedPcs saved = FogHubSavedPcs.get(FogHubCatalogActivity.this);
                        if (saved.pendingPairing(selectedPc, sessionId) == null &&
                                saved.access(FogHubCatalogActivity.this, pcs, selectedAccount, selectedPc, true) != FogHubSavedPcs.Access.RESUME) {
                            throw new FogHubConnection.NoSavedPairing();
                        }
                        ComputerDetails host = task.verifyActiveHost(pcs, address, selectedPc, sessionId, token);
                        ComputerDetails pairing = saved.pairedComputer(pcs, selectedPc);
                        if (pairing == null) throw new FogHubConnection.NoSavedPairing();
                        FogHubSavedPcs.rememberDevice(FogHubCatalogActivity.this, selectedAccount, selectedPc, pairing);
                        deliver(request, () -> {
                            if (connection != task) return;
                            releaseConnection();
                            openApps(host, sessionId);
                        });
                    } catch (IOException | RuntimeException failure) {
                        deliver(request, () -> {
                            if (connection != task) return;
                            releaseConnection();
                            if (failure instanceof FogHubConnection.RentalClosed ended) {
                                rentalClosed(ended.sessionId);
                                return;
                            }
                            if (failure instanceof FogHubConnection.CertificateChanged) {
                                FogHubSavedPcs.certificateChanged(FogHubCatalogActivity.this, selectedAccount, selectedPc);
                            }
                            retryHostWhenActive = failure instanceof FogHubConnection.RestorePending;
                            missingPairing = failure instanceof FogHubConnection.NoSavedPairing;
                            if (!missingPairing && !retryHostWhenActive) {
                                FogHubErrorReporter.connectionFailed("restore", failure);
                            }
                            int message = R.string.foghub_active_not_ready;
                            if (missingPairing) message = R.string.foghub_active_pairing_missing;
                            else if (failure instanceof FogHubConnection.RestorePending pending && pending.accessDenied()) {
                                message = R.string.foghub_resume_access_denied;
                            }
                            activeError(getString(message));
                        });
                    }
                });
                return;
            }
            JSONObject approved = quote;
            String token = bearer;
            boolean restore = resumeRequested;
            Boolean bonus = useBonus;
            worker.execute(() -> {
                IOException error = null;
                ComputerDetails connected = null;
                try {
                    String current = session.read();
                    if (!token.equals(current)) {
                        runOnUiThread(() -> {
                            if (connection != task || isFinishing() || isDestroyed()) return;
                            releaseConnection();
                            if (current == null) signIn();
                            else loadQuote();
                        });
                        return;
                    }
                    ComputerDetails verified = task.connect(pcs, approved, token, restore, bonus);
                    ComputerDetails pairing = FogHubSavedPcs.get(FogHubCatalogActivity.this).pairedComputer(pcs, selectedPc);
                    if (pairing != null) {
                        FogHubSavedPcs.rememberDevice(FogHubCatalogActivity.this, selectedAccount, selectedPc, pairing);
                        connected = verified;
                    }
                } catch (IOException e) {
                    error = e;
                    if (e instanceof FogHubConnection.AlreadyPaired recognized) {
                        FogHubSavedPcs.rememberDevice(FogHubCatalogActivity.this, selectedAccount, selectedPc, recognized.host);
                    }
                }
                IOException outcome = error;
                ComputerDetails host = connected;
                runOnUiThread(() -> {
                    if (connection != task || isFinishing() || isDestroyed()) return;
                    releaseConnection();
                    if (!sameShortcutOwner()) return;
                    if (outcome == null) {
                        Toast.makeText(getApplicationContext(), R.string.foghub_connected, Toast.LENGTH_SHORT).show();
                        markRentalChanged();
                        if (host != null && visible) openApps(host, task.confirmedSessionId());
                        else beginRecovery();
                    } else if (outcome instanceof FogHubConnection.RentalClosed ended) {
                        rentalClosed(ended.sessionId);
                    } else if (outcome instanceof FogHubConnection.ActiveRental active) {
                        // Recovery can still open the app list. Only its final failure is reportable.
                        activeSessionId = active.sessionId;
                        if (active.getCause() instanceof FogHubConnection.CertificateChanged) {
                            FogHubSavedPcs.certificateChanged(FogHubCatalogActivity.this, selectedAccount, selectedPc);
                        }
                        beginRecovery();
                    } else if (outcome instanceof FogHubConnection.NoSavedPairing) {
                        missingPairing = true;
                        loadQuote();
                    } else if (outcome instanceof FogHubConnection.AlreadyPaired) {
                        missingPairing = false;
                        pairRecognized = true;
                        screen = Screen.QUOTE;
                        if (visible) loadQuote();
                    } else if (outcome instanceof FogHubConnection.BindingConflict) {
                        quoteError(getString(R.string.foghub_binding_conflict));
                    } else if (outcome instanceof FogHubConnection.PinHostNotReady) {
                        FogHubErrorReporter.connectionFailed("pairing", outcome);
                        quoteError(getString(R.string.foghub_pin_host_not_ready));
                    } else if (outcome instanceof FogHubConnection.TermsChanged) {
                        showQuote(((FogHubConnection.TermsChanged) outcome).preflight, token, true);
                    } else if (outcome instanceof FogHubConnection.SessionUncertain) {
                        beginRecovery();
                    } else if (outcome instanceof FogHubConnection.QuoteUnavailable) {
                        quoteError(getString(R.string.foghub_request_failed));
                    } else if (outcome instanceof ApiException && ((ApiException) outcome).status == 401) {
                        signIn();
                    } else {
                        FogHubErrorReporter.connectionFailed("connect", outcome);
                        quoteError(outcome instanceof ApiException ? apiError((ApiException) outcome)
                                : getString(R.string.foghub_host_failed));
                    }
                });
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            if (!bound) return;
            FogHubConnection task = connection;
            releaseConnection();
            if (screen == Screen.ACTIVE) activeError(getString(R.string.foghub_host_failed));
            else if (task != null && task.wasSubmitted()) beginRecovery();
            else quoteError(getString(R.string.foghub_host_failed));
        }
    };

    private void openApps(ComputerDetails host, long sessionId) {
        if (!visible || isFinishing()) return;
        cancelRecheck();
        Intent apps = new Intent(this, AppView.class).putExtra(AppView.NAME_EXTRA, host.name)
                .putExtra(AppView.UUID_EXTRA, host.uuid).putExtra(AppView.FOGHUB_HOST_EXTRA, true);
        if (sessionId > 0 && selectionOwner != null && selectionOwner.equals(session.revision())) {
            apps.putExtras(FogHubSessionsActivity.forClose(this, pcId, sessionId, selectionOwner));
        }
        if (fromPcShortcut()) {
            startActivity(apps);
            finish();
        } else {
            screen = Screen.APPS;
            invalidatePc(pcId);
            startActivityForResult(apps, PICK_APPS);
        }
    }

    private void unbindManager() {
        if (bound) unbindService(manager);
        bound = false;
    }

    private void releaseConnection() {
        if (connection != null) connection.cancel();
        connection = null;
        unbindManager();
        bearer = null;
        quote = null;
    }

    private void beginRecovery() {
        markRentalChanged();
        retryHostWhenActive = false;
        checksLeft = 3;
        checkSession();
    }

    private void markRentalChanged() {
        FogHubBalancePreview.shared.clear();
        rentalMayHaveChanged = true;
        setResult(RESULT_OK, new Intent().putExtra(FogHubActivity.CHANGED_PC, pcId));
    }

    private void activeError(String status) {
        screen = Screen.ACTIVE;
        LinearLayout body = message(status, R.string.foghub_check_session, this::beginRecovery);
        if (activeSessionId > 0) {
            Button close = new Button(this, null, 0, R.style.FogHubProfileAction);
            close.setGravity(Gravity.CENTER);
            close.setText(R.string.foghub_history_close);
            close.setOnClickListener(v -> closeActive());
            body.addView(close);
        }
        refresh.setAction(this::beginRecovery);
        scheduleIdleRentalCheck();
    }

    private void closeActive() {
        if (openingClose || activeSessionId <= 0 || !TextUtils.equals(selectionOwner, session.revision())) return;
        cancelRecheck();
        cancelRead();
        openingClose = true;
        if (bound) releaseConnection();
        startActivityForResult(FogHubSessionsActivity.forClose(this, pcId, activeSessionId, selectionOwner), CLOSE_RENTAL);
    }

    private void rentalClosed(long sessionId) {
        markRentalChanged();
        invalidatePc(pcId);
        closedSessionId = sessionId;
        activeSessionId = 0;
        pcStatus = null;
        missingPairing = false;
        retryHostWhenActive = false;
        authorizedAddress = null;
        checksLeft = 3;
        screen = Screen.QUOTE;
        if (!stopped) loadQuote();
    }

    private void recheckLater(String reason) {
        if (activeSessionId > 0) activeError(reason);
        else {
            screen = Screen.UNCERTAIN;
            message(reason, R.string.foghub_check_session, this::beginRecovery);
            refresh.setAction(this::beginRecovery);
        }
        scheduleRecheck();
    }

    private void scheduleRecheck() {
        if (checksLeft > 0 && visible && !openingClose) {
            cancelRecheck();
            checksLeft--;
            main.postDelayed(recheck, 2000L << (2 - checksLeft));
        }
    }

    private void cancelRecheck() {
        main.removeCallbacks(recheck);
        main.removeCallbacks(idleRentalCheck);
    }

    private boolean waitForResume() {
        long remaining = FogHubSavedPcs.resumeDelay(this, pcId, null);
        if (remaining == 0) return false;
        cancelRead();
        connectionPage();
        busy(getString(R.string.foghub_restoring));
        main.postDelayed(recheck, remaining);
        return true;
    }

    private void scheduleIdleRentalCheck() {
        if (visible && !openingClose && screen == Screen.ACTIVE && activeSessionId > 0) {
            cancelRecheck();
            main.postDelayed(idleRentalCheck, FogHubConnection.RENTAL_CHECK_INTERVAL_MS);
        }
    }

    private void checkIdleRental() {
        if (visible && !openingClose && screen == Screen.ACTIVE && connection == null && activeSessionId > 0) {
            readKnownRental(retryHostWhenActive ? this::checkSession : this::scheduleIdleRentalCheck,
                    ignored -> scheduleIdleRentalCheck());
        }
    }

    private void checkSession() {
        if (!sameShortcutOwner()) return;
        cancelRecheck();
        confirmedNoRental = false;
        screen = activeSessionId > 0 ? Screen.ACTIVE : Screen.UNCERTAIN;
        if ((!visible && stopped) || openingClose) return;
        if (selectionOwner == null) selectionOwner = session.revision();
        if (!TextUtils.equals(selectionOwner, session.revision())) { clearSelection(); loadQuote(); return; }
        if (bound) releaseConnection();
        if (waitForResume()) return;
        if (!retryHostWhenActive) {
            connectionPage();
            busy(getString(activeSessionId > 0 ? R.string.foghub_active_connecting : R.string.foghub_checking_rental));
        }
        withAccount(this::readSession, this::recheckLater);
    }

    private void readSession() {
        if (activeSessionId == 0) {
            read(Endpoint.SESSIONS, FogHubHistory.activePcQuery(pcId), page -> {
                try {
                    activeSessionId = FogHubHistory.activeSessionForPc(page, pcId);
                } catch (IOException invalid) {
                    recheckLater(getString(R.string.foghub_invalid_response));
                    return;
                }
                if (activeSessionId > 0) checkSession();
                else if (checksLeft > 0) recheckLater(getString(R.string.foghub_checking_rental));
                else loadQuote(); // Only the user can confirm a new rental.
            }, this::recheckLater);
            return;
        }
        fetch(Endpoint.PLAY_SUCCESS, FogHubSavedPcs.playSuccessQuery(this, pcId, activeSessionId), (result, token) -> {
            JSONObject report = result.optJSONObject("session");
            if (!FogHubHistory.isSession(report, activeSessionId, pcId)) {
                reconcileKnown(getString(R.string.foghub_session_changed));
                return;
            }
            updatePc(result.optJSONObject("pc"));
            fetch(Endpoint.PLAY_INFO, quoteQuery(report.optInt("game_id"), true), (info, owner) -> {
                try {
                    if (info.optJSONObject("pc").optInt("id") != pcId) throw new IOException();
                    authorizedAddress = FogHubConnection.parseAddress(info.optString("url_moonlight"));
                } catch (IOException invalid) {
                    activeError(getString(R.string.foghub_invalid_response));
                    return;
                }
                verifyActive(owner);
            }, ignored -> verifyActive(token));
        }, this::reconcileKnown);
    }

    private void reconcileKnown(String reason) {
        readKnownRental(() -> recheckLater(reason), this::recheckLater);
    }

    private void readKnownRental(Runnable active, Consumer<String> unavailable) {
        long id = activeSessionId;
        read(Endpoint.SESSION, Collections.singletonMap("id", Long.toString(id)), data -> {
            JSONObject item = data.optJSONObject("session");
            if (!FogHubHistory.isSession(item, id, pcId)) {
                unavailable.accept(getString(R.string.foghub_session_changed));
            } else if (item.optInt("status") == FogHubHistory.CLOSED) {
                rentalClosed(id);
            } else if (item.optInt("status") == FogHubHistory.ACTIVE) {
                String name = FogHubDisplay.text(item, "pc_name");
                if (!TextUtils.isEmpty(name)) pcName = name;
                active.run();
            } else unavailable.accept(getString(R.string.foghub_invalid_response));
        }, unavailable);
    }

    private void verifyActive(String token) {
        bearer = token;
        connection = new FogHubConnection(getApplicationContext(), accountId);
        bindManager();
    }

    private void leaveConnectionPage() {
        cancelRecheck();
        cancelRead();
        quote = null;
        bearer = null;
        if (fromPcShortcut()) finish();
        else {
            invalidatePc(pcId);
            catalog.showCurrent();
        }
    }

    private void navigateBack() {
        if (showingHome()) {
            super.onBackPressed();
            return;
        }
        if (screen == Screen.PROFILE) {
            if (account != null && account.handleBack()) return;
            if (visitedCatalog) showCatalog(catalogTab);
            else returnHome();
            return;
        }
        if (screen == Screen.CONNECTING) {
            if (connection == null) {
                leaveConnectionPage();
                return;
            }
            new AlertDialog.Builder(this)
                    .setMessage(R.string.foghub_cancel_connection)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.foghub_interrupt, (dialog, which) -> {
                        FogHubConnection task = connection;
                        if (task == null) return;
                        releaseConnection();
                        if (task.wasSubmitted()) beginRecovery();
                        else leaveConnectionPage();
                    }).show();
            return;
        }
        if (screen != Screen.BROWSE) {
            if (bound) releaseConnection();
            leaveConnectionPage();
        } else if (!catalog.back()) {
            returnHome();
        }
    }

    @Override public void onBackPressed() { navigateBack(); }

    @Override public boolean onPrepareOptionsMenu(Menu menu) {
        menu.removeItem(R.id.foghub_open_filters);
        menu.removeItem(R.string.foghub_refresh_page);
        if (showingHome()) return super.onPrepareOptionsMenu(menu);
        if (screen == Screen.PROFILE) {
            if (account != null) account.addRefreshMenu(menu);
        } else {
            if (screen == Screen.BROWSE) catalog.addPcMenu(menu);
            refresh.addMenu(menu);
        }
        return super.onPrepareOptionsMenu(menu);
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            navigateBack();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void savePanes(Bundle out) {
        out.putInt("catalogTab", catalogTab);
        out.putString("gamesOwner", session.revision());
        for (int tab = 0; tab < panes.length; tab++) {
            if (panes[tab] != null && panes[tab].initialized) {
                Bundle saved = new Bundle();
                panes[tab].pages.save(saved);
                out.putBundle(tab == FogHubTabs.GAMES ? "gamesTab" : "pcsTab", saved);
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (!fromPcShortcut()) savePanes(out);
        out.putBoolean("visitedCatalog", visitedCatalog);
        out.putString("screen", screen.name());
        out.putInt("pc", pcId);
        out.putInt("game", gameId);
        out.putLong("activeSession", activeSessionId);
        out.putString("selectionOwner", selectionOwner);
        out.putLong("closedSession", closedSessionId);
        out.putBoolean("openingClose", openingClose);
        out.putBoolean("rentalChanged", rentalMayHaveChanged || (connection != null && connection.wasSubmitted()));
        if (useBonus != null) out.putBoolean("useBonus", useBonus);
        out.putBoolean("missingPairing", missingPairing);
        out.putBoolean("pairRecognized", pairRecognized);
        out.putBoolean("signInForStatus", signInForStatus);
    }

    @Override protected void onStop() {
        super.onStop();
        visible = false;
        cancelRecheck();
        if (screen == Screen.CONNECTING && (connection == null ||
                (!resumeRequested && connection.cancelBeforeSubmission()))) screen = Screen.QUOTE;
        stopped = true;
        if (screen == Screen.BROWSE) catalog.suspendTab();
        else if (screen == Screen.QUOTE || screen == Screen.UNCERTAIN || screen == Screen.ACTIVE) {
            cancelRead();
            if (bound) releaseConnection();
        }
        refreshFavorites();
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        UiHelper.setLocale(this);
        if (screen == Screen.BROWSE) catalog.configurationChanged();
        if (content == null) return; // Home can be shown before the catalog has been opened.
        LinearLayout columns = content.findViewById(R.id.foghub_quote_columns);
        if (columns != null) FogHubRentalViews.fitFeatures(columns);
    }

    @Override protected void onStart() {
        super.onStart();
        visible = true;
        if (!sameShortcutOwner() || !stopped) return;
        stopped = false;
        if (screen == Screen.BROWSE) catalog.resumeTab();
        if (!openingClose && (screen == Screen.QUOTE || screen == Screen.ACTIVE)) loadQuote();
        if (screen == Screen.UNCERTAIN) beginRecovery();
    }

    @Override protected void onDestroy() {
        if (stopObserving != null) stopObserving.run();
        cancelRecheck();
        cancelRead();
        for (CatalogPane pane : panes) {
            if (pane != null) pane.pages.close();
        }
        artwork.close();
        releaseConnection();
        worker.shutdownNow();
        super.onDestroy();
    }
}
