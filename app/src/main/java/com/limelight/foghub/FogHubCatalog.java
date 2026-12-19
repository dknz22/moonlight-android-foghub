package com.limelight.foghub;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SearchView;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.R;
import com.limelight.foghub.FogHubApi.Endpoint;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.function.Consumer;

import static com.limelight.foghub.FogHubDisplay.setOptional;
import static com.limelight.foghub.FogHubDisplay.text;

final class FogHubCatalog {
    private enum Page { GAMES, GAME, PCS, PC_LIBRARY, PC_FILTERS }
    static final int MAX_QUERY = 256;

    private final FogHubCatalogActivity host;
    private final FogHubArtwork artwork;
    private final Handler main = new Handler(Looper.getMainLooper());
    private FogHubPcFilter.Regions regions = new FogHubPcFilter.Regions(Endpoint.PCS, 0);
    private FogHubCatalogPages gameRows = new FogHubCatalogPages(), pcRows = new FogHubCatalogPages();
    private FogHubCatalogPages incoming;
    private FogHubPcFilter.Source incomingSource;
    private final LinkedHashSet<Integer> changedPcs = new LinkedHashSet<>();
    private final LinkedHashSet<Integer> refreshingPcs = new LinkedHashSet<>();
    private Page page;
    private String query = "", pcQuery = "", gameName = "", gameTag = "", thumbnail = "";
    private int mode, gameId, detailOffset;
    private FogHubPcFilter pcFilter = FogHubPcFilter.NONE, priorFilter;
    private FogHubCatalogPages priorRows;
    private FogHubPcFilter.Source pcSource;
    private FogHubCatalogFilters editor;
    private FogHubPcLibrary library;
    private Bundle filterDraft;
    private JSONObject game;
    private int savingGame;
    private AbsListView list;
    private View focusOnListEntry;
    private Rows adapter;
    private SearchView search;
    private ScrollView detailScroll;
    private LinearLayout notice;
    private TextView count;
    private Button regionButton;
    private ImageButton filterButton;
    private View pcControls;
    private AlertDialog regionDialog;
    private boolean regionOpen, regionOwnsRead, favoritesStale;
    private boolean canLoadMore;
    private boolean suspended = true;
    private int pendingPage;
    private View retainedFocus;
    private Parcelable gameGridState;
    private Runnable debounce, favoriteLogin;

    FogHubCatalog(FogHubCatalogActivity host, FogHubArtwork artwork, int tab) {
        this.host = host;
        this.artwork = artwork;
        page = tab == FogHubTabs.GAMES ? Page.GAMES : Page.PCS;
    }

    private void changePcGame(int id) {
        if (id == regions.gameId) return;
        resetPcData(regions.endpoint, id, "", null);
        pcFilter = FogHubPcFilter.NONE;
        filterDraft = null;
    }

    private void resetPcData(Endpoint endpoint, int gameId, String name, String selectedRegionName) {
        pcQuery = name;
        regions = new FogHubPcFilter.Regions(endpoint, gameId, name);
        regions.rememberLabel(pcFilter.region, selectedRegionName);
        pcRows = new FogHubCatalogPages();
        pcSource = null;
        priorRows = null;
        priorFilter = null;
        favoriteLogin = null;
        favoritesStale = false;
    }

    void favoriteAccountChanged() {
        refreshFavorites(null, false);
    }

    void gameAccountChanged() {
        savingGame = 0;
        boolean showing = !suspended;
        close();
        gameRows = new FogHubCatalogPages();
        gameGridState = null;
        clearGame();
        library = null;
        regionOpen = false;
        changePcGame(0);
        page = Page.GAMES;
        if (showing) showPage();
    }

    void refreshFavorites() {
        if (regions.endpoint != Endpoint.FAVORITE_PCS) return;
        if (pcRows.firstPage == 0 || favoriteLogin != null) refreshFavorites(null, true);
        else {
            favoritesStale = true;
            if (page == Page.PCS && incoming != null) {
                if (!suspended) {
                    host.cancelRead();
                    host.refresh.setBusy(false);
                }
                pendingPage = 0;
                discardIncoming();
            }
            refreshChangedPc();
        }
    }

    void favoriteSignIn(Runnable signIn) {
        refreshFavorites(signIn, false);
    }

    private void refreshFavorites(Runnable signIn, boolean keepRegionName) {
        if (regions.endpoint != Endpoint.FAVORITE_PCS) return;
        boolean pcPage = page == Page.PCS || page == Page.PC_FILTERS;
        boolean showing = pcPage && !suspended;
        if (showing) leave();
        else if (pcPage) releaseViews();
        FogHubCatalogPages previous = pcRows;
        resetPcData(Endpoint.FAVORITE_PCS, regions.gameId, pcQuery, keepRegionName ? regions.label(pcFilter.region) : null);
        pcRows.restoreAnchor(previous.saveAnchor());
        if (!keepRegionName && filterDraft != null) filterDraft.remove("regionName");
        favoriteLogin = signIn;
        if (signIn != null) regionOpen = false;
        if (showing) showPage();
    }

    private void clearGame() {
        gameId = 0;
        gameName = gameTag = thumbnail = "";
        game = null;
        detailOffset = 0;
    }

    void showCurrent() {
        if (!suspended) leave();
        resumeTab();
    }

    private void showPage() {
        suspended = false;
        if (page == Page.PC_LIBRARY) {
            host.catalogPage(R.string.foghub_pcs, false, false);
            int pcId = library.pcId;
            library.show(host.signedIn(), () -> host.playInfo(pcId, gameId));
            return;
        }
        host.refresh.setAction(page == Page.GAMES || page == Page.GAME || page == Page.PCS && favoriteLogin == null
                ? this::manualRefresh : null);
        if (page == Page.PC_FILTERS) {
            editPcFilters();
            return;
        }
        if (page == Page.GAME) {
            host.catalogPage(R.string.foghub_game_detail, false, true);
            addNotice();
            if (game == null) loadGame(); else showGame(null);
            return;
        }
        boolean games = page == Page.GAMES;
        View tab = host.catalogPage(games ? R.string.foghub_games : R.string.foghub_pcs,
                games || gameId == 0, games || gameId > 0);
        if (games) gameFilters(); else pcFilters();
        addNotice();
        addList(tab != null ? tab : regionButton);
        host.invalidateOptionsMenu();
    }

    void manualRefresh() {
        if (page == Page.GAME) {
            loadGame();
        } else if (list != null) {
            rememberPosition();
            incoming = rows().freshWindow();
            incomingSource = null;
            if (page == Page.PCS) refreshingPcs.addAll(changedPcs);
            loadPage(incoming.anchorPage);
        }
    }

    void invalidatePc(int pcId) {
        if (pcId <= 0) return;
        changedPcs.add(pcId);
        refreshChangedPc();
    }

    private void refreshChangedPc() {
        if (suspended || page != Page.PCS || list == null || regionOpen || favoriteLogin != null ||
                host.refresh.isBusy()) return;
        if (changedPcs.isEmpty()) {
            if (favoritesStale) manualRefresh();
            return;
        }
        int id = changedPcs.iterator().next();
        FogHubCatalogPages.Row row = pcRows.row(id);
        if (row == null) {
            manualRefresh();
            return;
        }
        canLoadMore = false;
        host.refresh.setBusy(true);
        host.read(Endpoint.PC, Collections.singletonMap("id", String.valueOf(id)), result -> {
            JSONObject pc = result.optJSONObject("pc");
            int previous = row.data.optInt("status", -1);
            if (pcRows.updatePcStatus(id, pc)) {
                adapter.notifyDataSetChanged();
                // The detail endpoint cannot confirm favorite/game membership or the provider's new rank.
                if (previous == pc.optInt("status") && regions.endpoint == Endpoint.PCS
                        && gameId == 0 && regions.name.isEmpty() && !pcFilter.active()) {
                    changedPcs.remove(id);
                    showRows(false);
                    return;
                }
            }
            manualRefresh();
        }, error -> manualRefresh());
    }

    private View add(int layout) {
        View view = host.getLayoutInflater().inflate(layout, host.content, false);
        view.setSaveFromParentEnabled(false);
        host.content.addView(view);
        return view;
    }

    private void gameFilters() {
        View filters = add(R.layout.foghub_catalog_game_filters);
        bindSearch(filters.findViewById(R.id.foghub_catalog_search), query, value -> {
            boolean changed = !query.trim().equals(value.trim());
            query = value;
            if (changed) resetRows(true);
        });
        RadioGroup group = filters.findViewById(R.id.foghub_genres);
        for (String label : host.getResources().getStringArray(R.array.foghub_game_modes)) {
            RadioButton button = (RadioButton) host.getLayoutInflater().inflate(R.layout.foghub_game_collection, group, false);
            button.setText(label);
            button.setContentDescription(label);
            button.setOnCheckedChangeListener((choice, checked) -> {
                if (checked) choice.post(() -> revealCollection(choice));
            });
            group.addView(button);
        }
        group.check(group.getChildAt(mode).getId());
        group.setOnCheckedChangeListener((g, id) -> {
            mode = g.indexOfChild(g.findViewById(id));
            hideKeyboard();
            resetRows(false);
        });
        filters.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (right - left < oldRight - oldLeft) {
                View focused = group.getFocusedChild();
                revealCollection(focused != null ? focused : group.getChildAt(mode));
            }
        });
    }

    private static void revealCollection(View choice) {
        Rect bounds = new Rect();
        choice.getDrawingRect(bounds);
        choice.requestRectangleOnScreen(bounds, true);
    }

    private void bindSearch(SearchView field, String value, Consumer<String> changed) {
        search = field;
        configureSearchInput(field);
        field.setQuery(value, false);
        field.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override public boolean onQueryTextChange(String input) {
                if (!suspended) changed.accept(input);
                return true;
            }
            @Override public boolean onQueryTextSubmit(String input) {
                if (debounce != null) {
                    cancelDebounce();
                    loadPage(1);
                }
                hideKeyboard();
                return true;
            }
        });
    }

    static void configureSearchInput(View view) {
        if (view instanceof EditText) {
            EditText field = (EditText) view;
            InputFilter[] filters = Arrays.copyOf(field.getFilters(), field.getFilters().length + 1);
            filters[filters.length - 1] = new InputFilter.LengthFilter(MAX_QUERY);
            field.setFilters(filters);
            enableTvKeyboard(field);
        } else if (view instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) view;
            for (int i = 0; i < parent.getChildCount(); i++) configureSearchInput(parent.getChildAt(i));
        }
    }

    static boolean enableTvKeyboard(EditText field) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                field.getContext().getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            field.setOnClickListener(v -> {
                InputMethodManager ime = v.getContext().getSystemService(InputMethodManager.class);
                if (ime != null) ime.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
            });
            return true;
        }
        return false;
    }

    private void hideKeyboard() {
        View focus = host.getCurrentFocus();
        if (focus != null && (editor != null || search != null && search.hasFocus())) {
            InputMethodManager input = (InputMethodManager) host.getSystemService(FogHubCatalogActivity.INPUT_METHOD_SERVICE);
            if (input != null) input.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            focus.clearFocus();
        }
    }

    private void pcFilters() {
        View filters = add(R.layout.foghub_catalog_pc_filters);
        pcControls = filters;
        fitPcControls();
        bindSearch(filters.findViewById(R.id.foghub_pc_search), pcQuery, value -> {
            pcQuery = value;
            if (regions.name.equals(value.trim())) return;
            resetPcData(regions.endpoint, gameId, value, regions.label(pcFilter.region));
            updatePcFilter();
            resetRows(true);
        });
        View selected = filters.findViewById(R.id.foghub_selected_game);
        if (gameId > 0) {
            ((TextView) selected.findViewById(R.id.foghub_row_name)).setText(gameName);
            setOptional(selected.findViewById(R.id.foghub_row_details), gameTag);
            artwork.bind(selected.findViewById(R.id.foghub_art), thumbnail, false);
            selected.setOnClickListener(v -> back());
        } else {
            selected.setVisibility(View.GONE);
        }
        RadioGroup collection = filters.findViewById(R.id.foghub_pc_collection);
        collection.check(regions.endpoint == Endpoint.FAVORITE_PCS ? R.id.foghub_pcs_favorite : R.id.foghub_pcs_all);
        collection.setOnCheckedChangeListener((group, checked) -> {
            Endpoint endpoint = checked == R.id.foghub_pcs_favorite ? Endpoint.FAVORITE_PCS : Endpoint.PCS;
            if (regions.endpoint == endpoint) return;
            cancelDebounce();
            host.cancelRead();
            discardIncoming();
            resetPcData(endpoint, gameId, pcQuery, regions.label(pcFilter.region));
            host.refresh.setAction(this::manualRefresh);
            updatePcFilter();
            host.invalidateOptionsMenu();
            bindAdapter();
            loadPage(1);
        });
        count = filters.findViewById(R.id.foghub_count);
        regionButton = filters.findViewById(R.id.foghub_region_filter);
        regionButton.setOnClickListener(v -> chooseRegion());
        filterButton = filters.findViewById(R.id.foghub_catalog_filter_button);
        filterButton.setOnClickListener(v -> openPcFilters());
        updatePcFilter();
        if (gameId > 0 && !regionButton.isInTouchMode()) regionButton.requestFocus();
    }

    private boolean widePcs() {
        Configuration config = host.getResources().getConfiguration();
        return config.orientation == Configuration.ORIENTATION_LANDSCAPE && config.screenWidthDp >= 640;
    }

    private void fitPcControls() {
        boolean compact = widePcs();
        LinearLayout toolbar = pcControls.findViewById(R.id.foghub_pc_toolbar);
        toolbar.setOrientation(compact ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        for (int i = 0; i < toolbar.getChildCount(); i++) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(compact ? 0 : -1, -2,
                    compact ? (i == 0 ? 2 : 3) : 0);
            if (i == 1) {
                if (compact) size.setMarginStart(host.dp(8));
                else size.topMargin = host.dp(8);
            }
            toolbar.getChildAt(i).setLayoutParams(size);
        }
        pcControls.findViewById(R.id.foghub_pc_columns).setVisibility(compact && favoriteLogin == null ? View.VISIBLE : View.GONE);
        LinearLayout scope = pcControls.findViewById(R.id.foghub_catalog_scope);
        boolean wide = host.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        scope.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        for (int i = 0; i < scope.getChildCount(); i++) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(wide ? 0 : -1, -2, wide ? 1 : 0);
            if (i == 1) {
                if (wide) size.setMarginStart(host.dp(8));
                else size.topMargin = host.dp(8);
            }
            scope.getChildAt(i).setLayoutParams(size);
        }
    }

    private void updatePcFilter() {
        if (regionButton == null) return;
        int controlsVisibility = favoriteLogin == null ? View.VISIBLE : View.GONE;
        pcControls.findViewById(R.id.foghub_pc_columns).setVisibility(widePcs() ? controlsVisibility : View.GONE);
        pcControls.findViewById(R.id.foghub_catalog_search_bar).setVisibility(controlsVisibility);
        regionButton.setVisibility(controlsVisibility);
        filterButton.setColorFilter(pcFilter.active() ? FogHubDisplay.accent(host) : Color.WHITE);
        filterButton.setContentDescription(host.getString(pcFilter.active()
                ? R.string.foghub_catalog_filter_active : R.string.foghub_filters));
        regionButton.setText(regionLabel(pcFilter.region));
        count.setVisibility(pcRows.total < 0 || favoriteLogin != null ? View.GONE : View.VISIBLE);
        if (pcRows.total >= 0) {
            count.setText(host.getResources().getQuantityString(R.plurals.foghub_pc_count, pcRows.total, pcRows.total));
        }
    }

    private String regionLabel(int id) {
        if (id == 0) return host.getString(R.string.foghub_all_regions);
        String name = regions.label(id);
        return name == null ? host.getString(R.string.foghub_region_number, id) : name;
    }

    private void chooseRegion() {
        if (regionDialog != null) return;
        cancelDebounce();
        if (page == Page.PCS && host.refresh.isBusy()) {
            host.cancelRead();
            discardIncoming();
            canLoadMore = false;
            regionOwnsRead = true;
        }
        host.refresh.setBusy(true);
        regionOpen = true;
        loadRegions();
    }

    private AlertDialog.Builder regionPicker() {
        return new AlertDialog.Builder(host, R.style.FogHubCatalogDialog).setTitle(R.string.foghub_catalog_region)
                .setNegativeButton(android.R.string.cancel, (dialog, which) -> closeRegion(dialog))
                .setOnCancelListener(this::closeRegion);
    }

    private void loadRegions() {
        FogHubCatalogPages.Query request = regions.query(SystemClock.elapsedRealtime());
        if (request == null) {
            showRegionChoices();
            return;
        }
        // The catalog has one cancellable reader. Suspend list pagination while the picker uses it.
        regionOwnsRead = true;
        canLoadMore = false;
        String message = host.getString(R.string.foghub_catalog_regions_loading, request.parameters.get("page"));
        if (regionDialog == null) {
            regionDialog = regionPicker().setMessage(message).setPositiveButton(R.string.foghub_retry, null).show();
            regionDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> loadRegions());
        } else regionDialog.setMessage(message);
        regionDialog.getButton(AlertDialog.BUTTON_POSITIVE).setVisibility(View.GONE);
        host.read(request.endpoint, request.parameters, result -> {
            if (regions.add(result, SystemClock.elapsedRealtime())) loadRegions();
            else regionError(host.getString(R.string.foghub_invalid_response));
        }, this::regionError);
    }

    private void regionError(String message) {
        regionDialog.setMessage(message);
        regionDialog.getButton(AlertDialog.BUTTON_POSITIVE).setVisibility(View.VISIBLE);
    }

    private void showRegionChoices() {
        dismissRegionDialog();
        int selected = editor == null ? pcFilter.region : editor.selectedRegion();
        ArrayList<Integer> ids = regions.ids(selected);
        String[] labels = new String[ids.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = regionLabel(ids.get(i));
        regionDialog = regionPicker()
                .setSingleChoiceItems(labels, ids.indexOf(selected), (dialog, which) -> {
                    if (dialog != regionDialog) return;
                    int region = ids.get(which);
                    if (editor != null) editor.selectRegion(region, labels[which]);
                    else if (pcFilter.region != region) {
                        regionOpen = false;
                        applyPc(new FogHubPcFilter(region, pcFilter.maxPing, pcFilter.maxPrice,
                                pcFilter.minRating, pcFilter.order));
                        return;
                    }
                    closeRegion(dialog);
                }).show();
    }

    private void dismissRegionDialog() {
        if (regionDialog != null) regionDialog.dismiss();
        regionDialog = null;
    }

    private void closeRegion(DialogInterface dialog) {
        if (dialog != regionDialog) return;
        regionOpen = false;
        dismissRegionDialog();
        if (regionOwnsRead) {
            regionOwnsRead = false;
            if (page == Page.PCS) showCurrent();
            else host.cancelRead();
        } else host.refresh.setBusy(false);
    }

    void addPcMenu(Menu menu) {
        if (page != Page.PCS || list == null || favoriteLogin != null) return;
        MenuItem item = menu.add(Menu.NONE, R.id.foghub_open_filters, Menu.NONE,
                pcFilter.active() ? R.string.foghub_catalog_filter_active : R.string.foghub_filters);
        item.setIcon(R.drawable.ic_foghub_filters);
        if (pcFilter.active()) item.getIcon().mutate().setTint(FogHubDisplay.accent(host));
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        item.setOnMenuItemClickListener(it -> { openPcFilters(); return true; });
    }

    private void openPcFilters() {
        leave();
        regionOpen = false;
        page = Page.PC_FILTERS;
        filterDraft = null;
        showPage();
    }

    private void editPcFilters() {
        host.catalogPage(R.string.foghub_catalog_pc_filters, false, false);
        if (favoriteLogin != null) {
            addNotice();
            showFavoriteSignIn();
            return;
        }
        editor = new FogHubCatalogFilters(host, add(R.layout.foghub_catalog_filters_form));
        Bundle draft = filterDraft == null ? Bundle.EMPTY : filterDraft;
        editor.computers(pcFilter, regionLabel(draft.getInt("region", pcFilter.region)),
                draft, this::chooseRegion, this::applyPc);
        if (regionOpen) chooseRegion();
    }

    private void resetGameFilters() {
        leave();
        gameRows = new FogHubCatalogPages();
        gameGridState = null;
        query = "";
        mode = 0;
        showPage();
    }

    private void applyPc(FogHubPcFilter selected) {
        leave();
        if (selected.region != pcFilter.region || !selected.needsAll()
                || pcSource != null && selected.order == FogHubPcFilter.Order.FOGHUB && !pcSource.providerOrder) {
            pcSource = null;
        }
        else if (pcSource == null && !pcFilter.needsAll() && pcRows.containsAll()) {
            pcSource = FogHubPcFilter.Source.from(pcRows);
        }
        priorFilter = selected.needsAll() ? pcFilter : null;
        priorRows = selected.needsAll() ? pcRows : null;
        pcFilter = selected;
        pcRows = new FogHubCatalogPages();
        filterDraft = null;
        page = Page.PCS;
        showPage();
    }

    private void addNotice() {
        notice = new LinearLayout(host);
        notice.setOrientation(LinearLayout.VERTICAL);
        notice.setGravity(Gravity.CENTER);
        notice.setPadding(host.dp(16), host.dp(8), host.dp(16), host.dp(8));
        notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        notice.setVisibility(View.GONE);
        host.content.addView(notice, -1, -2);
    }

    private void status(String message, Runnable retry) {
        regularNotice();
        notice.setVisibility(message == null ? View.GONE : View.VISIBLE);
        if (message == null) return;
        TextView label = new TextView(host);
        label.setGravity(Gravity.CENTER);
        label.setText(message);
        notice.addView(label, -1, -2);
        if (retry != null) noticeButton(R.string.foghub_retry, retry);
    }

    private void noticeButton(int title, Runnable action) {
        Button button = new Button(host, null, android.R.attr.borderlessButtonStyle);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener(v -> action.run());
        notice.addView(button, -2, -2);
    }

    private void regularNotice() {
        notice.removeAllViews();
        notice.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        if (list != null) list.setVisibility(View.VISIBLE);
    }

    private void showFavoriteSignIn() {
        showEmpty(R.string.foghub_catalog_favorites_guest, true, favoriteLogin);
    }

    void gameFavoriteSignIn() {
        pendingPage = 0;
        discardIncoming();
        host.refresh.setAction(null);
        showEmpty(R.string.foghub_game_favorites_guest, true, host::signInForFavorites);
    }

    private boolean favoriteGames() {
        return FogHubCatalogPages.gameMode(mode) == FogHubCatalogPages.FAVORITE_GAMES_MODE;
    }

    private void showEmpty(int title, boolean guest, Runnable action) {
        notice.removeAllViews();
        notice.setVisibility(View.VISIBLE);
        notice.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        if (list != null) list.setVisibility(View.GONE);
        View empty = host.getLayoutInflater().inflate(R.layout.foghub_catalog_empty, notice, false);
        notice.addView(empty);
        ((TextView) empty.findViewById(R.id.foghub_empty_title)).setText(title);
        Button button = empty.findViewById(R.id.foghub_empty_action);
        if (guest) {
            ((LinearLayout) empty.findViewById(R.id.foghub_empty_position)).setGravity(Gravity.TOP);
            empty.findViewById(R.id.foghub_empty_panel).setBackgroundResource(R.drawable.foghub_profile_group);
            ((ImageView) empty.findViewById(R.id.foghub_empty_icon)).setImageResource(R.drawable.ic_foghub_bookmark);
            button.setBackgroundResource(R.drawable.foghub_wallet_primary);
            button.setTextColor(host.getResources().getColor(R.color.foghub_wallet_background));
            button.setText(R.string.foghub_catalog_favorite_sign_in);
            button.getLayoutParams().width = ViewGroup.LayoutParams.MATCH_PARENT;
        }
        button.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null) button.setOnClickListener(v -> action.run());
    }

    private void loading() {
        regularNotice();
        notice.setVisibility(View.VISIBLE);
        notice.addView(new ProgressBar(host), host.dp(28), host.dp(28));
    }

    private FogHubCatalogPages rows() {
        return page == Page.GAMES ? gameRows : pcRows;
    }

    private void addList(View entryFocus) {
        if (page == Page.GAMES) {
            GridView grid = new GridView(host);
            grid.setNumColumns(gameColumns());
            grid.setHorizontalSpacing(host.dp(4));
            grid.setVerticalSpacing(host.dp(8));
            grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
            list = grid;
        } else {
            ListView computers = new ListView(host);
            computers.setItemsCanFocus(true);
            computers.setDivider(new ColorDrawable(Color.TRANSPARENT));
            computers.setDividerHeight(host.dp(7));
            list = computers;
        }
        list.setPadding(host.dp(12), host.dp(4), host.dp(12), host.dp(8));
        list.setId(android.R.id.list);
        list.setSaveEnabled(false);
        if (page == Page.GAMES) list.setSelector(R.drawable.foghub_navigation_item);
        host.content.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        // On recreation Android can assign the default tab focus after the list is attached.
        focusOnListEntry = entryFocus;
        list.setRecyclerListener(view -> {
            RowViews row = (RowViews) view.getTag();
            if (row != null && row.art != null) artwork.cancel(row.art);
        });
        if (page == Page.GAMES) {
            list.setOnItemClickListener((parent, view, position, id) -> {
                if (position < 0 || position >= adapter.getCount()) return;
                FogHubCatalogPages.Row selected = adapter.getItem(position);
                if (selected.id != id) return;
                leave();
                gameId = selected.id;
                gameName = name(selected.data, true);
                gameTag = firstTag(selected.data);
                thumbnail = FogHubArtwork.url(selected.data, false);
                game = null;
                detailOffset = 0;
                page = Page.GAME;
                showPage();
            });
        }
        bindAdapter();
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {}
            @Override public void onScroll(AbsListView view, int first, int visible, int total) {
                if (suspended || !canLoadMore || visible == 0 || total == 0) return;
                FogHubCatalogPages data = rows();
                if (first < 3 && data.firstPage > 1) loadPage(data.firstPage - 1);
                else if (first + visible >= total - 3 && data.nextPage() > 0) loadPage(data.nextPage());
            }
        });
        if (page == Page.PCS && favoriteLogin != null) {
            showFavoriteSignIn();
        } else if (page == Page.PCS && regionOpen) {
            regionOwnsRead = true;
            chooseRegion();
        } else if (rows().firstPage == 0) loadPage(rows().nextPage());
        else {
            showRows(true);
            if (page == Page.PCS && pcRows.verifyingPcs()) loadPage(pcRows.nextPage());
        }
    }

    private void bindAdapter() {
        canLoadMore = false;
        adapter = new Rows(rows(), page == Page.GAMES);
        list.setAdapter(adapter);
    }

    private void resetRows(boolean delay) {
        cancelDebounce();
        host.cancelRead();
        discardIncoming();
        host.refresh.setAction(this::manualRefresh);
        host.refresh.setBusy(true);
        if (page == Page.GAMES) {
            artwork.cancelAll();
            gameRows = new FogHubCatalogPages();
            gameGridState = null;
        }
        bindAdapter();
        status(null, null);
        if (delay) {
            pendingPage = 1;
            debounce = () -> {
                debounce = null;
                loadPage(1);
            };
            main.postDelayed(debounce, 300);
        } else loadPage(1);
    }

    private void cancelDebounce() {
        if (debounce != null) {
            main.removeCallbacks(debounce);
            debounce = null;
        }
    }

    private void loadPage(int number) {
        pendingPage = number;
        canLoadMore = false;
        host.refresh.setBusy(true);
        if (page == Page.PCS && pcFilter.needsAll()) {
            loadSelection();
            return;
        }
        FogHubCatalogPages data = incoming == null ? rows() : incoming;
        FogHubCatalogPages.Query request = page == Page.GAMES
                ? FogHubCatalogPages.games(query, FogHubCatalogPages.gameMode(mode), number)
                : data.pcQuery(pcFilter, regions, number);
        if (request == null) {
            pendingPage = 0;
            discardIncoming();
            host.refresh.setAction(null);
            status(host.getString(R.string.foghub_search_minimum), null);
            return;
        }
        boolean verifying = data.verifyingPcs();
        if (incoming != null) {
            if (rows().firstPage == 0 || !rows().rows.isEmpty()) status(null, null);
        }
        else if (verifying) status(host.getString(R.string.foghub_catalog_rows_loading, data.nextPage()), null);
        else if (data.rows.isEmpty()) loading();
        else status(null, null);
        host.read(request.endpoint, request.parameters, result -> {
            pendingPage = 0;
            int oldFirst = data.firstPage;
            if (oldFirst > 0 || incoming != null) rememberPosition();
            if (page == Page.PCS) {
                if (!data.addPcs(number, result)) {
                    readError(host.getString(R.string.foghub_invalid_response), () -> loadPage(number));
                    return;
                }
            } else data.add(number, result);
            if (data.firstPage == 0 || data.verifyingPcs() && (verifying || incoming != null)) {
                loadPage(data.nextPage());
                return;
            }
            boolean replaced = commitIncoming();
            if (page == Page.PCS) {
                rememberRegions(result);
                updatePcFilter();
            }
            adapter.notifyDataSetChanged();
            showRows(replaced || verifying || oldFirst != data.firstPage);
            if (data.verifyingPcs()) loadPage(data.nextPage());
        }, error -> readError(error, () -> loadPage(number)));
    }

    private boolean commitIncoming() {
        if (incoming == null) return false;
        boolean hadListFocus = list.hasFocus() && !list.isInTouchMode();
        incoming.keepVisibleId(rows());
        if (page == Page.GAMES) gameRows = incoming;
        else {
            pcRows = incoming;
            pcSource = incomingSource;
            favoritesStale = false;
            changedPcs.removeAll(refreshingPcs);
        }
        discardIncoming();
        bindAdapter();
        // Replacing the adapter removes the focused PC row before the new rows are laid out.
        if (hadListFocus) focusOnListEntry = host.getCurrentFocus();
        return true;
    }

    private void discardIncoming() {
        incoming = null;
        incomingSource = null;
        refreshingPcs.clear();
    }

    private void readError(String error, Runnable retry) {
        pendingPage = 0;
        boolean refreshing = incoming != null;
        discardIncoming();
        host.refresh.setBusy(false);
        status(error, refreshing ? host.refresh::start : retry);
    }

    private void rememberRegions(JSONObject result) {
        JSONArray items = result.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++) {
            JSONObject pc = items.optJSONObject(i);
            if (pc != null) regions.rememberLabel(pc.optInt("region"), text(pc, "region_name"));
        }
        regions.onPcPage(pcFilter, pcRows, pcSource, SystemClock.elapsedRealtime());
    }

    private void loadSelection() {
        pendingPage = 1;
        host.refresh.setBusy(true);
        boolean replacing = incoming != null;
        boolean providerOrder = pcFilter.order == FogHubPcFilter.Order.FOGHUB;
        if (replacing && incomingSource == null) incomingSource = new FogHubPcFilter.Source(providerOrder);
        if (!replacing && pcSource == null) pcSource = new FogHubPcFilter.Source(providerOrder);
        FogHubPcFilter.Source source = replacing ? incomingSource : pcSource;
        if (source.next == 0) {
            FogHubPcFilter filter = pcFilter;
            if (!replacing) loading();
            host.compute(regions.endpoint, () -> source.select(filter), result -> {
                pendingPage = 0;
                rememberPosition();
                (replacing ? incoming : pcRows).filtered(result);
                commitIncoming();
                regions.onPcPage(pcFilter, pcRows, source, SystemClock.elapsedRealtime());
                priorRows = null;
                priorFilter = null;
                updatePcFilter();
                adapter.notifyDataSetChanged();
                showRows(true);
            });
            return;
        }
        if (replacing) status(null, null);
        else {
            status(host.getString(R.string.foghub_catalog_rows_loading, source.next), null);
            noticeButton(android.R.string.cancel, this::cancelSelection);
        }
        FogHubCatalogPages.Query request = source.query(pcFilter, regions);
        host.read(request.endpoint, request.parameters, result -> {
            if (!source.add(result)) {
                if (!replacing) pcSource = null;
                selectionError(host.getString(R.string.foghub_invalid_response));
                return;
            }
            if (!replacing) rememberRegions(result);
            loadSelection();
        }, this::selectionError);
    }

    private void selectionError(String error) {
        boolean replacing = incoming != null;
        readError(error, this::loadSelection);
        if (!replacing && priorRows != null) noticeButton(android.R.string.cancel, this::cancelSelection);
    }

    private void cancelSelection() {
        if (priorRows == null) {
            host.cancelRead();
            pcSource = null;
            readError(host.getString(R.string.foghub_catalog_load_cancelled), () -> loadPage(1));
            return;
        }
        leave();
        pcSource = null;
        pcFilter = priorFilter;
        pcRows = priorRows;
        priorFilter = null;
        priorRows = null;
        showPage();
    }

    private void showRows(boolean restorePosition) {
        FogHubCatalogPages data = rows();
        boolean unsearchedFavorites = regions.endpoint == Endpoint.FAVORITE_PCS && regions.name.isEmpty();
        int emptyMessage = page == Page.GAMES ? R.string.foghub_games_empty : unsearchedFavorites
                ? R.string.foghub_catalog_favorites_empty : R.string.foghub_pcs_empty;
        if (page == Page.GAMES && favoriteGames() && query.trim().isEmpty()) {
            emptyMessage = R.string.foghub_game_favorites_empty;
        }
        if (data.rows.isEmpty()) {
            Runnable reset = null;
            if (page == Page.PCS && (pcFilter.active() || !regions.name.isEmpty())) {
                reset = () -> {
                    resetPcData(regions.endpoint, gameId, "", null);
                    applyPc(FogHubPcFilter.NONE);
                };
            } else if (page == Page.GAMES && (mode != 0 || !query.trim().isEmpty())) {
                reset = this::resetGameFilters;
            }
            showEmpty(emptyMessage, false, reset);
        } else status(null, null);
        if (restorePosition && !data.rows.isEmpty()) restorePosition(data);
        canLoadMore = !data.verifyingPcs();
        host.refresh.setBusy(!canLoadMore);
        if (canLoadMore) refreshChangedPc();
    }

    private void restorePosition(FogHubCatalogPages data) {
        restorePosition(data, data.topForScreen(host.getResources().getConfiguration().screenHeightDp));
    }

    private void restorePosition(FogHubCatalogPages data, int offset) {
        int position = data.anchorIndex();
        View focused = host.getCurrentFocus();
        boolean focusRow = data.focusedId != 0 && !list.isInTouchMode()
                && (list.hasFocus() || focused == null || focused == focusOnListEntry);
        if (focusRow) list.requestFocus();
        // GridView uses its saved scroll position when there is no selection in touch mode.
        if (list instanceof GridView && list.isInTouchMode() && gameGridState != null) {
            list.onRestoreInstanceState(gameGridState);
        }
        // A newly created AbsListView computes its list padding during its first measure.
        int rowTop = list.getPaddingTop() + offset;
        list.setSelectionFromTop(position, rowTop - list.getListPaddingTop());
        if (focusRow && page == Page.PCS) {
            AbsListView target = list;
            int rowId = data.rows.get(position).id;
            int control = data.focusedBookmark ? R.id.foghub_pc_more : R.id.foghub_pc_open;
            target.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                     int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    target.removeOnLayoutChangeListener(this);
                    if (target == list && target.hasFocus() && !target.isInTouchMode()
                            && target.getSelectedItemId() == rowId) {
                        View row = target.getSelectedView();
                        if (row != null) row.findViewById(control).requestFocus();
                    }
                }
            });
        }
    }

    private void loadGame() {
        host.refresh.setBusy(true);
        if (detailScroll == null && !host.refresh.isRefreshing()) loading();
        else status(null, null);
        host.read(FogHubApi.Endpoint.GAME, Collections.singletonMap("id", String.valueOf(gameId)), result -> {
            JSONObject selected = result.optJSONObject("game");
            if (selected == null || selected.optInt("id") != gameId) {
                readError(host.getString(R.string.foghub_invalid_response), host.refresh::start);
                return;
            }
            game = selected;
            gameName = name(game, true);
            gameTag = firstTag(game);
            thumbnail = FogHubArtwork.url(game, false);
            showGame(null);
            host.refresh.setBusy(false);
        }, error -> readError(error, host.refresh::start));
    }

    private int gameColumns() {
        return Math.max(2, host.getResources().getConfiguration().screenWidthDp / 180);
    }

    void configurationChanged() {
        if (list instanceof GridView) {
            GridView grid = (GridView) list;
            int columns = gameColumns();
            if (grid.getNumColumns() != columns) {
                // setNumColumns removes the existing row views immediately.
                boolean hasAnchor = grid.getChildCount() > 0;
                if (hasAnchor) rememberPosition();
                grid.setNumColumns(columns);
                if (hasAnchor && !gameRows.rows.isEmpty()) restorePosition(gameRows, 0);
            }
        }
        if (pcControls != null) {
            fitPcControls();
            if (page == Page.PCS && list != null && adapter != null) {
                rememberPosition();
                adapter.notifyDataSetChanged();
                restorePosition(pcRows, 0);
            }
        }
        if (page == Page.PC_LIBRARY) library.configurationChanged();
        if (detailScroll == null || !detailScroll.isShown()) return;
        showGame(host.content.findViewById(R.id.foghub_art));
    }

    private void showGame(ImageView retainedArt) {
        int focusId = R.id.foghub_find_computers;
        if (detailScroll != null) {
            View focused = host.content.findFocus();
            focusId = focused == null ? View.NO_ID : focused.getId();
            detailOffset = detailScroll.getScrollY();
            if (retainedArt == null) artwork.cancelAll();
            host.content.removeAllViews();
            addNotice();
        }
        status(null, null);
        View detail = add(R.layout.foghub_catalog_game_detail);
        ImageView art = detail.findViewById(R.id.foghub_art);
        String url = FogHubArtwork.url(game, true);
        if (url.isEmpty()) art.setVisibility(View.GONE);
        else if (retainedArt != null) artwork.transfer(retainedArt, art);
        else artwork.bind(art, url, true);
        ((TextView) detail.findViewById(R.id.foghub_detail_name)).setText(gameName);
        LinearLayout labels = detail.findViewById(R.id.foghub_detail_tags);
        JSONArray tags = game.optJSONArray("tags");
        for (int i = 0; tags != null && i < tags.length(); i++) {
            String tag = tagName(tags, i);
            if (tag.isEmpty()) continue;
            TextView pill = new TextView(host);
            pill.setText(tag);
            pill.setPadding(host.dp(9), host.dp(4), host.dp(9), host.dp(4));
            pill.setBackgroundResource(R.drawable.foghub_profile_group);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
            size.setMarginEnd(host.dp(6));
            labels.addView(pill, size);
        }
        detail.findViewById(R.id.foghub_tags_scroll).setVisibility(labels.getChildCount() == 0 ? View.GONE : View.VISIBLE);
        setOptional(detail.findViewById(R.id.foghub_detail_pc_count), gameCount(game));
        setOptional(detail.findViewById(R.id.foghub_description), text(game, "description"));
        bindGameFavorite(detail.findViewById(R.id.foghub_game_favorite));
        Button find = detail.findViewById(R.id.foghub_find_computers);
        find.setOnClickListener(v -> {
            leave();
            changePcGame(gameId);
            page = Page.PCS;
            showPage();
        });
        detailScroll = detail.findViewById(R.id.foghub_game_scroll);
        View target = focusId == View.NO_ID ? null : detail.findViewById(focusId);
        if (target != null && !target.isInTouchMode()) target.requestFocus();
        ScrollView scroll = detailScroll;
        if (detailOffset != 0) scroll.post(() -> scroll.scrollTo(0, detailOffset));
    }

    private void bindGameFavorite(ImageButton button) {
        boolean saved = game.optBoolean("is_favorite", favoriteGames());
        button.setImageResource(saved ? R.drawable.ic_foghub_catalog_saved : R.drawable.ic_foghub_bookmark);
        String label = host.getString(saved ? R.string.foghub_game_favorite_remove : R.string.foghub_game_favorite_add);
        button.setContentDescription(label);
        if (Build.VERSION.SDK_INT >= 26) button.setTooltipText(label);
        button.setAlpha(savingGame == 0 ? 1f : 0.5f);
        button.setOnClickListener(v -> {
            if (savingGame != 0 || host.refresh.isBusy()) return;
            if (!host.signedIn()) {
                host.signInForFavorites();
                return;
            }
            int id = gameId;
            savingGame = id;
            button.setAlpha(0.5f);
            // Removing a row shifts page boundaries. On Back fetch around the previous anchor.
            if (favoriteGames()) {
                gameRows = gameRows.freshWindow();
                gameGridState = null;
            }
            host.setGameFavorite(id, !saved, error -> {
                savingGame = 0;
                if (error == 0) {
                    if (gameId == id && game != null) markFavorite(game, !saved);
                    FogHubCatalogPages.Row row = gameRows.row(id);
                    if (row != null) markFavorite(row.data, !saved);
                    if (page == Page.GAMES && adapter != null) adapter.notifyDataSetChanged();
                }
                if (!suspended && page == Page.GAME && detailScroll != null) {
                    bindGameFavorite(host.content.findViewById(R.id.foghub_game_favorite));
                    if (gameId == id && error != 0) {
                        status(host.getString(error), null);
                        if (error == R.string.foghub_game_favorites_guest) {
                            noticeButton(R.string.foghub_catalog_favorite_sign_in, host::signInForFavorites);
                        } else noticeButton(R.string.foghub_refresh_page, this::loadGame);
                        return;
                    }
                    if (gameId == id) status(null, null);
                }
                Toast.makeText(host, error != 0 ? error : saved ? R.string.foghub_game_favorite_removed
                        : R.string.foghub_game_favorite_added, Toast.LENGTH_SHORT).show();
            });
        });
    }

    private static void markFavorite(JSONObject item, boolean saved) {
        try {
            item.put("is_favorite", saved);
        } catch (org.json.JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String name(JSONObject item, boolean isGame) {
        String name = text(item, "name");
        return name.isEmpty() ? host.getString(isGame ? R.string.foghub_game_number : R.string.foghub_pc_number,
                item.optInt("id")) : name;
    }

    private String gameCount(JSONObject item) {
        int n = FogHubCatalogPages.gamePcCount(item);
        if (n < 0) return "";
        return n == 0 ? host.getString(R.string.foghub_catalog_game_pc_empty)
                : host.getResources().getQuantityString(R.plurals.foghub_game_pc_count, n, n);
    }

    private static String firstTag(JSONObject game) {
        JSONArray tags = game.optJSONArray("tags");
        for (int i = 0; tags != null && i < tags.length(); i++) {
            String name = tagName(tags, i);
            if (!name.isEmpty()) return name;
        }
        return "";
    }

    private static String tagName(JSONArray tags, int index) {
        Object tag = tags.opt(index);
        if (tag instanceof String) return ((String) tag).trim();
        return tag instanceof JSONObject ? text((JSONObject) tag, "name") : "";
    }

    private CharSequence portraitGpu(String gpu, String modes) {
        SpannableStringBuilder line = new SpannableStringBuilder();
        if (!gpu.isEmpty()) line.append(gpu, new StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!modes.isEmpty()) {
            if (!gpu.isEmpty()) line.append("   ");
            int start = line.length();
            line.append(modes.replace("|*", "*").replace("|", "\u00a0·\u00a0"));
            line.setSpan(new ForegroundColorSpan(FogHubDisplay.accent(host)), start, line.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return line;
    }

    private static final class RowViews {
        final ImageView art, pcIcon;
        final int layout;
        final View rateSeparator;
        final ImageView mic, launcher, calendar, savedGame;
        final TextView modes, merchant, bonus;
        final TextView name, details, metrics, rate, gpu, cpu;
        final View open;
        final ImageButton more;

        RowViews(View view, int layout) {
            this.layout = layout;
            rateSeparator = view.findViewById(R.id.foghub_rate_separator);
            pcIcon = view.findViewById(R.id.foghub_row_pc_icon);
            modes = view.findViewById(R.id.foghub_row_modes);
            merchant = view.findViewById(R.id.foghub_row_merchant);
            bonus = view.findViewById(R.id.foghub_row_bonus);
            mic = view.findViewById(R.id.foghub_tag_mic);
            launcher = view.findViewById(R.id.foghub_tag_launcher);
            calendar = view.findViewById(R.id.foghub_tag_calendar);
            gpu = view.findViewById(R.id.foghub_row_gpu);
            cpu = view.findViewById(R.id.foghub_row_cpu);
            art = view.findViewById(R.id.foghub_art);
            savedGame = view.findViewById(R.id.foghub_game_saved);
            name = view.findViewById(R.id.foghub_row_name);
            details = view.findViewById(R.id.foghub_row_details);
            metrics = view.findViewById(R.id.foghub_row_metrics);
            rate = view.findViewById(R.id.foghub_row_rate);
            open = view.findViewById(R.id.foghub_pc_open);
            more = view.findViewById(R.id.foghub_pc_more);
        }
    }

    private final class Rows extends BaseAdapter {
        final FogHubCatalogPages data;
        final boolean games;

        Rows(FogHubCatalogPages data, boolean games) {
            this.data = data;
            this.games = games;
        }

        @Override public int getCount() { return data.rows.size(); }
        @Override public FogHubCatalogPages.Row getItem(int position) { return data.rows.get(position); }
        @Override public long getItemId(int position) { return getItem(position).id; }
        @Override public boolean hasStableIds() { return true; }

        @Override public View getView(int position, View view, ViewGroup parent) {
            boolean portrait = !games && host.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
            int layout = games ? R.layout.foghub_catalog_game_row : portrait ? R.layout.foghub_catalog_pc_portrait
                    : widePcs() ? R.layout.foghub_catalog_pc_wide : R.layout.foghub_catalog_pc_row;
            if (view == null || ((RowViews) view.getTag()).layout != layout) {
                view = host.getLayoutInflater().inflate(layout, parent, false);
                view.setTag(new RowViews(view, layout));
            }
            RowViews row = (RowViews) view.getTag();
            FogHubCatalogPages.Row selected = getItem(position);
            JSONObject item = selected.data;
            if (games) {
                row.savedGame.setVisibility(item.optBoolean("is_favorite", favoriteGames()) ? View.VISIBLE : View.GONE);
                row.name.setText(name(item, true));
                // GridView lays out the next row from the last cell, so reserve the same caption lines in every tile.
                row.details.setText(firstTag(item));
                row.metrics.setText(gameCount(item));
                if (!suspended) artwork.bind(row.art, FogHubArtwork.url(item, false), false);
            } else {
                String status = FogHubDisplay.pcStatus(host, item);
                String pcName = name(item, false);
                int pcId = selected.id;
                row.open.setOnClickListener(v -> {
                    leave();
                    library = new FogHubPcLibrary(host, artwork, pcId, pcName);
                    page = Page.PC_LIBRARY;
                    showPage();
                });
                view.setOnClickListener(v -> row.open.performClick());
                view.setFocusable(false);
                row.more.setImageResource(regions.endpoint == Endpoint.FAVORITE_PCS
                        ? R.drawable.ic_foghub_catalog_saved : R.drawable.ic_foghub_bookmark);
                row.more.setContentDescription(host.getString(R.string.foghub_catalog_pc_favorite_actions, pcName));
                row.more.setOnClickListener(v -> host.openFavorite(pcId, pcName));
                row.name.setText(pcName);
                setOptional(row.merchant, text(item, "merchant"));
                int bonusMinutes = item.optInt("bonus_minutes");
                setOptional(row.bonus, bonusMinutes > 0
                        ? host.getString(R.string.foghub_catalog_bonus_minutes, bonusMinutes) : "");
                String location = FogHubDisplay.details(status, text(item, "region_name"));
                setOptional(row.details, status.isEmpty() ? location : FogHubDisplay.withPcStatusDot(host, item, location));
                String modes = FogHubPcFeatures.modes(item);
                if (portrait) {
                    setOptional(row.gpu, portraitGpu(text(item, "gpu"), modes));
                } else {
                    row.pcIcon.setColorFilter(item.optInt("status") == 1 ? FogHubDisplay.accent(host) : Color.WHITE);
                    setOptional(row.gpu, text(item, "gpu"));
                    setOptional(row.modes, modes);
                }
                row.mic.setVisibility(Boolean.TRUE.equals(FogHubPcFeatures.microphone(item)) ? View.VISIBLE : View.GONE);
                row.calendar.setVisibility(Boolean.TRUE.equals(FogHubPcFeatures.booking(item)) ? View.VISIBLE : View.GONE);
                String launcher = FogHubPcFeatures.launcher(item, gameId);
                row.launcher.setVisibility(launcher.isEmpty() ? View.GONE : View.VISIBLE);
                row.launcher.setContentDescription(launcher);
                row.launcher.setImageResource(launcher.matches("(?i)steam(\\s.*)?")
                        ? R.drawable.ic_foghub_steam : R.drawable.ic_foghub_launcher);
                setOptional(row.cpu, text(item, "cpu"));
                String ping = FogHubDisplay.ping(host, item);
                String rating = FogHubDisplay.rating(host, item, "rating_total");
                String missing = host.getString(R.string.foghub_value_unknown);
                String shownPing = ping == null ? missing : ping;
                String shownRating = rating == null ? missing : rating;
                row.metrics.setText(shownPing + (portrait ? "    " : "   ·   ") + host.getString(R.string.foghub_catalog_star, shownRating));
                row.metrics.setContentDescription(host.getString(R.string.foghub_catalog_pc_metrics_description, shownPing, shownRating));
                long price = FogHubPcFilter.price(item);
                setOptional(row.rate, price < 0 ? "" : FogHubDisplay.rate(host, price));
                if (portrait) row.rateSeparator.setVisibility(row.rate.getVisibility());
            }
            return view;
        }
    }

    boolean back() {
        if (page == Page.PC_LIBRARY) {
            leave();
            library = null;
            page = Page.PCS;
            showPage();
            return true;
        }
        if (regionOpen) {
            if (page == Page.PCS && !canLoadMore) regionOwnsRead = true;
            closeRegion(regionDialog);
            return true;
        }
        if (page == Page.PC_FILTERS) {
            leave();
            filterDraft = null;
            page = Page.PCS;
            showPage();
            return true;
        }
        if (page == Page.PCS && gameId > 0) {
            leave();
            page = Page.GAME;
            showPage();
            return true;
        }
        if (page == Page.GAME) {
            leave();
            clearGame();
            page = Page.GAMES;
            showPage();
            return true;
        }
        return false;
    }

    private void rememberPosition() {
        if (suspended) return;
        if (list != null && list.getChildCount() > 0) {
            FogHubCatalogPages data = rows();
            int first = list.getFirstVisiblePosition();
            if (list instanceof GridView) {
                gameGridState = first > 0 && list.isInTouchMode() ? list.onSaveInstanceState() : null;
            }
            View focus = list.findFocus();
            int position = focus == null || list.isInTouchMode() ? -1
                    : focus == list ? list.getSelectedItemPosition() : list.getPositionForView(focus);
            View selected = list.getChildAt(position - first);
            if (selected != null && position >= 0 && position < data.rows.size()) {
                data.focusedId = data.rows.get(position).id;
                data.focusedBookmark = focus.getId() == R.id.foghub_pc_more;
                data.screenHeightDp = host.getResources().getConfiguration().screenHeightDp;
                data.remember(position, selected.getTop() - list.getPaddingTop());
            } else {
                data.focusedId = 0;
                data.remember(first, list.getChildAt(0).getTop() - list.getPaddingTop());
            }
        }
        if (detailScroll != null) detailOffset = detailScroll.getScrollY();
    }

    void suspendTab() {
        if (suspended) return;
        if (list == null || page == Page.PCS && gameId != 0 || regionOpen) {
            leave();
            return;
        }
        rememberPosition();
        retainedFocus = list.hasFocus() ? null : host.content.findFocus();
        suspended = true;
        cancelDebounce();
        host.cancelRead();
        artwork.cancelAll();
        host.refresh.setBusy(false);
        hideKeyboard();
    }

    void resumeTab() {
        if (!suspended) return;
        if (list == null) {
            showPage();
            return;
        }
        suspended = false;
        configurationChanged();
        FogHubCatalogPages data = rows();
        if (!data.rows.isEmpty()) restorePosition(data);
        if (retainedFocus != null && !retainedFocus.isInTouchMode()) retainedFocus.requestFocus();
        retainedFocus = null;
        if (page == Page.GAMES) {
            int first = list.getFirstVisiblePosition();
            for (int i = 0; i < list.getChildCount() && first + i < data.rows.size(); i++) {
                RowViews row = (RowViews) list.getChildAt(i).getTag();
                artwork.bind(row.art, FogHubArtwork.url(data.rows.get(first + i).data, false), false);
            }
        }
        if (pendingPage > 0) loadPage(pendingPage);
        else refreshChangedPc();
    }

    void leave() {
        if (suspended) return;
        host.invalidateOptionsMenu();
        rememberPosition();
        suspended = true;
        if (library != null) library.leave();
        host.refresh.setAction(null);
        host.cancelRead();
        dismissRegionDialog();
        regionOwnsRead = false;
        hideKeyboard();
        artwork.cancelAll();
        releaseViews();
    }

    private void releaseViews() {
        discardIncoming();
        canLoadMore = false;
        pendingPage = 0;
        retainedFocus = null;
        cancelDebounce();
        if (list != null) {
            list.setOnScrollListener(null);
            list.setOnItemClickListener(null);
            list.setAdapter(null);
        }
        if (search != null) search.setOnQueryTextListener(null);
        if (editor != null) filterDraft = editor.save();
        editor = null;
        list = null;
        focusOnListEntry = null;
        adapter = null;
        search = null;
        notice = null;
        regionButton = null;
        filterButton = null;
        pcControls = null;
        count = null;
        detailScroll = null;
    }

    void close() {
        if (suspended) releaseViews();
        else leave();
    }

    void save(Bundle out) {
        rememberPosition();
        out.putString("page", page.name());
        out.putString("query", boundedText(query, MAX_QUERY));
        out.putInt("mode", mode);
        out.putInt("gameId", gameId);
        out.putString("gameName", boundedText(gameName, 256));
        out.putString("gameTag", boundedText(gameTag, MAX_QUERY));
        if (thumbnail.length() <= 4096) out.putString("thumbnail", thumbnail);
        out.putInt("detailOffset", detailOffset);
        out.putInt("pcScope", regions.gameId);
        out.putString("pcQuery", boundedText(pcQuery, MAX_QUERY));
        if (library != null) out.putBundle("pcLibrary", library.save());
        boolean favorites = regions.endpoint == Endpoint.FAVORITE_PCS;
        out.putBoolean("favoritePcs", favorites);
        out.putBoolean("regionOpen", regionOpen);
        out.putInt("region", pcFilter.region);
        String regionName = regions.label(pcFilter.region);
        if (!favorites && regionName != null) out.putString("regionName", boundedText(regionName, 96));
        out.putInt("maxPing", pcFilter.maxPing);
        out.putLong("maxPrice", pcFilter.maxPrice);
        out.putDouble("minRating", pcFilter.minRating);
        out.putInt("order", pcFilter.order.ordinal());
        Bundle draft = editor != null ? editor.save() : filterDraft;
        if (favorites && draft != null) {
            draft = new Bundle(draft);
            draft.remove("regionName");
        }
        out.putBundle("filterDraft", draft);
        out.putIntArray("gamesAnchor", gameRows.saveAnchor());
        out.putParcelable("gameGridState", gameGridState);
        out.putIntArray("pcsAnchor", pcRows.saveAnchor());
    }

    static String boundedText(String value, int limit) {
        if (value.length() <= limit) return value;
        return value.substring(0, Character.isHighSurrogate(value.charAt(limit - 1)) ? limit - 1 : limit);
    }

    void restore(Bundle state) {
        String savedPage = state.getString("page", Page.GAMES.name());
        page = "GAME_FILTERS".equals(savedPage) ? Page.GAMES : Page.valueOf(savedPage);
        query = boundedText(state.getString("query", ""), MAX_QUERY);
        mode = state.getInt("mode");
        if (mode < 0 || mode >= host.getResources().getStringArray(R.array.foghub_game_modes).length) mode = 0;
        gameId = state.getInt("gameId");
        gameName = state.getString("gameName", "");
        gameTag = state.getString("gameTag", "");
        thumbnail = state.getString("thumbnail", "");
        detailOffset = state.getInt("detailOffset");
        pcQuery = boundedText(state.getString("pcQuery", ""), MAX_QUERY);
        regions = new FogHubPcFilter.Regions(state.getBoolean("favoritePcs") ? Endpoint.FAVORITE_PCS : Endpoint.PCS,
                state.getInt("pcScope", gameId), pcQuery);
        if (page == Page.PC_LIBRARY) {
            library = FogHubPcLibrary.restore(host, artwork, state.getBundle("pcLibrary"));
            if (library == null) page = Page.PCS;
        }
        regionOpen = state.getBoolean("regionOpen") && (page == Page.PCS || page == Page.PC_FILTERS);
        int region = state.getInt("region");
        regions.rememberLabel(region, state.getString("regionName"));
        pcFilter = new FogHubPcFilter(region, state.getInt("maxPing", -1), state.getLong("maxPrice", -1),
                state.getDouble("minRating", -1), FogHubPcFilter.Order.values()[state.getInt("order")]);
        filterDraft = state.getBundle("filterDraft");
        if (filterDraft != null && filterDraft.getInt("region") > 0) {
            regions.rememberLabel(filterDraft.getInt("region"), filterDraft.getString("regionName"));
        }
        gameRows.restoreAnchor(state.getIntArray("gamesAnchor"));
        gameGridState = state.getParcelable("gameGridState");
        pcRows.restoreAnchor(state.getIntArray("pcsAnchor"));
    }

}
