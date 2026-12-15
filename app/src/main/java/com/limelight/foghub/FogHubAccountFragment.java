package com.limelight.foghub;

import android.app.Fragment;
import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Menu;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.foghub.FogHubApi.ApiException;
import com.limelight.foghub.FogHubApi.Endpoint;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import okhttp3.Call;

public final class FogHubAccountFragment extends Fragment {
    interface Host {
        void accountPageChanged(int title, boolean root);
        default void accountPcsChanged(int[] ids) {}
    }

    enum Page {
        LOGIN(R.string.foghub_sign_in_title), REGISTER(R.string.foghub_register),
        REGISTERED(R.string.foghub_registered), CHALLENGE(R.string.foghub_code),
        RECOVER(R.string.foghub_recover), LINK_SENT(R.string.foghub_recover),
        RESET(R.string.foghub_set_password), PASSWORD_CHANGED(R.string.foghub_set_password),
        PROFILE(R.string.foghub_account), EDIT(R.string.foghub_edit_profile),
        NOTIFICATIONS(R.string.foghub_notifications);

        final int title;

        Page(int title) {
            this.title = title;
        }
    }

    private interface Work<T> {
        T run() throws IOException;
    }

    interface Result<T> {
        void accept(T value) throws JSONException;
    }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile Call inFlight;
    private volatile int generation;
    private Endpoint activeEndpoint;
    private boolean busy;
    private FogHubSession session;
    private String owner;
    private Runnable stopObserving;
    private FogHubForms forms;
    private String token;
    private JSONObject user;
    private Runnable back;
    private LinearLayout fields;
    private ScrollView scroll;
    private TextView status, authNotice;
    private View progress;
    private FogHubRefresh refreshView;
    private boolean started, tabVisible, resumeRead;
    private Page page;
    private String childOwner;
    private static final int HISTORY = 1, BALANCE = 2;
    private Bundle pendingDraft;
    private final List<Consumer<Bundle>> draftFields = new ArrayList<>();

    @Override public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle state) {
        return inflater.inflate(R.layout.activity_foghub, container, false);
    }

    @Override public void onViewCreated(View view, Bundle state) {
        super.onViewCreated(view, state);
        view.setFitsSystemWindows(signInOnly());
        fields = view.findViewById(R.id.foghub_fields);
        // Only the owner-scoped draft may restore account fields, including across process death.
        fields.setSaveFromParentEnabled(false);
        scroll = view.findViewById(R.id.foghub_scroll);
        scroll.setFocusable(false);
        refreshView = FogHubRefresh.wrap(scroll);
        status = view.findViewById(R.id.foghub_status);
        progress = view.findViewById(R.id.foghub_progress);
        FogHubDisplay.fitWidth(scroll, view.findViewById(R.id.foghub_content));
        session = new FogHubSession(getActivity());
        owner = state == null ? session.revision() : state.getString("changedOwner");
        forms = new FogHubForms(this);
        if (state != null && Objects.equals(owner, session.revision())) {
            pendingDraft = state.getBundle("foghub.draft");
            childOwner = state.getString("childOwner");
        }
    }

    private boolean signInOnly() {
        return getActivity() instanceof FogHubActivity;
    }

    private void finishSignIn() {
        getActivity().setResult(Activity.RESULT_OK);
        getActivity().finish();
    }

    private void openAccount() {
        owner = session.revision();
        user = null;
        token = null;
        page(Page.PROFILE, null);
        run(null, session::read, saved -> {
            if (reloadChangedAccount()) return;
            token = saved;
            if (token == null) {
                openSignedOutPage();
            } else {
                profile();
                refresh();
            }
        });
    }

    void setTabVisible(boolean visible) {
        if (tabVisible == visible) return;
        tabVisible = visible;
        if (started) {
            if (visible) enter();
            else {
                ((InputMethodManager) getActivity().getSystemService(Activity.INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(scroll.getWindowToken(), 0);
                leave();
            }
        }
    }

    @Override public void onStart() {
        super.onStart();
        started = true;
        if (tabVisible) enter();
    }

    @Override public void onStop() {
        if (tabVisible) leave();
        started = false;
        super.onStop();
    }

    private void enter() {
        stopObserving = session.observeRevision(this::onSessionChanged);
        if (page == null) {
            if (reloadChangedAccount()) return;
            if (signInOnly()) openSignedOutPage();
            else openAccount();
        } else {
            onSessionChanged();
            updateChrome();
        }
        if (resumeRead) {
            resumeRead = false;
            if (!busy && token != null && !showRecentBalance()) readCurrent();
        }
    }

    private void leave() {
        if (busy && (activeEndpoint == Endpoint.ME || activeEndpoint == Endpoint.NOTIFICATIONS)) {
            resumeRead = true;
            cancelRequest();
            setBusy(false);
        } else if (!tabVisible && page == Page.PROFILE) {
            resumeRead = true;
        }
        stopObserving.run();
    }

    private void onSessionChanged() {
        if (!started || !tabVisible) return;
        // Local keystore operations check their own result when the worker returns.
        if (!busy || activeEndpoint != null) reloadChangedAccount();
        else if (!Objects.equals(owner, session.revision())) fields.setVisibility(View.INVISIBLE);
    }

    private boolean reloadChangedAccount() {
        String current = session.revision();
        if (Objects.equals(owner, current)) return false;
        cancelRequest();
        setBusy(false);
        owner = current;
        token = null;
        user = null;
        pendingDraft = null;
        childOwner = null;
        if (current == null) login();
        else if (signInOnly()) {
            finishSignIn();
        } else openAccount();
        return true;
    }

    private void openSignedOutPage() {
        switch (savedPage()) {
            case REGISTER -> forms.register();
            case REGISTERED -> registered();
            case RECOVER -> forms.recover();
            case RESET -> forms.reset();
            case LINK_SENT, PASSWORD_CHANGED -> forms.confirmation(savedPage(), null);
            default -> login();
        }
        pendingDraft = null;
    }

    void login() {
        page(Page.LOGIN, null);
        EditText username = field("login", R.string.foghub_login_label,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, "");
        rememberText("login", username);
        EditText password = field("password", R.string.foghub_password,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, "");
        Runnable submit = () -> {
            String name = username.getText().toString().trim();
            String secret = password.getText().toString();
            if (required(username, name) && required(password, secret)) {
                signIn(Endpoint.LOGIN, pair("login", name, "password", secret));
            }
        };
        button(R.string.foghub_sign_in, submit);
        submitOnDone(password, submit);
        link(R.string.foghub_register, forms::register);
        link(R.string.foghub_recover, forms::recover);
    }

    void signIn(Endpoint endpoint, JSONObject body) {
        request(endpoint, body, result -> {
            if ("2fa_required".equals(result.getString("result"))) {
                challenge(result);
                return;
            }
            // Registration has already succeeded, even if saving the local session fails.
            if (endpoint == Endpoint.REGISTER) {
                registered();
            }
            String bearer = result.getString("token");
            JSONObject account = result.getJSONObject("user");
            validateUser(account);
            String expected = owner;
            run(null, () -> session.saveIfRevision(expected, bearer, account.optLong("id")), saved -> {
                if (saved == null || !saved.equals(session.revision())) {
                    if (!reloadChangedAccount()) openAccount();
                    return;
                }
                owner = saved;
                token = bearer;
                user = account;
                if (signInOnly()) {
                    finishSignIn();
                } else {
                    profile();
                }
            });
        });
    }

    private void registered() {
        page(Page.REGISTERED, this::login);
        getActivity().getLayoutInflater().inflate(R.layout.foghub_auth_success, fields);
        button(R.string.foghub_return_login, this::login);
    }

    private void challenge(JSONObject response) throws JSONException {
        String temporary = response.getString("two_factor_token");
        long expires = SystemClock.elapsedRealtime() + 1000L * response.optInt("expires_in", 300);
        page(Page.CHALLENGE, this::login);
        note(response.optString("message", getString(R.string.foghub_code_sent)));
        EditText code = field("code", R.string.foghub_code, InputType.TYPE_CLASS_NUMBER, "");
        Runnable submit = () -> {
            if (SystemClock.elapsedRealtime() >= expires) {
                login();
                error(getString(R.string.foghub_code_expired));
                return;
            }
            String value = code.getText().toString().trim();
            if (required(code, value)) {
                signIn(Endpoint.LOGIN_2FA, pair("two_factor_token", temporary, "code", value));
            }
        };
        button(R.string.foghub_verify, submit);
        submitOnDone(code, submit);
    }

    private static JSONObject pair(String first, String value, String second, String other) {
        Map<String, String> body = new HashMap<>(2);
        body.put(first, value);
        body.put(second, other);
        return new JSONObject(body);
    }

    private boolean required(EditText field, String value) {
        if (!value.isEmpty()) {
            return true;
        }
        fieldError(field, getString(R.string.foghub_field_required));
        return false;
    }

    private boolean showRecentBalance() {
        if (page != Page.PROFILE || user == null || FogHubBalancePreview.shared.recent(owner) == null) return false;
        profile();
        return true;
    }

    private void refresh() {
        request(Endpoint.ME, null, result -> {
            JSONObject current = result.getJSONObject("user");
            Object amount = current.opt("balance");
            if (amount instanceof Integer || amount instanceof Long) {
                FogHubBalancePreview.shared.show(owner, ((Number) amount).longValue());
            }
            if (page == Page.EDIT) {
                validateUser(current);
                user = current;
                forms.refreshFields(current);
            } else {
                showUser(current);
            }
        });
    }

    private void readCurrent() {
        if (page == Page.NOTIFICATIONS) forms.refreshNotifications();
        else if (page == Page.PROFILE || page == Page.EDIT) refresh();
    }

    private static void validateUser(JSONObject value) throws JSONException {
        value.getLong("balance");
        if (!(value.get("login") instanceof String) || value.getString("login").isEmpty()) {
            throw new JSONException("Missing login");
        }
    }

    void showUser(JSONObject value) throws JSONException {
        validateUser(value);
        user = value;
        if (pendingDraft != null && value.getString("login").equals(pendingDraft.getString("owner")) &&
                (!pendingDraft.containsKey("revision") || Objects.equals(owner, pendingDraft.getString("revision")))) {
            if (restoring(Page.NOTIFICATIONS)) {
                forms.notifications();
                return;
            }
            if (restoring(Page.EDIT)) {
                forms.editProfile(user);
                pendingDraft = null;
                return;
            }
        }
        pendingDraft = null;
        profile();
    }

    void profile() {
        Page previous = page;
        if (previous != Page.PROFILE || fields.findViewById(R.id.foghub_profile_name) == null) {
            page(Page.PROFILE, null);
            getActivity().getLayoutInflater().inflate(R.layout.foghub_profile, fields);
            fields.findViewById(R.id.foghub_profile_balance).setOnClickListener(v ->
                    openChild(FogHubBalanceActivity.open(getActivity(), false), BALANCE));
            fields.findViewById(R.id.foghub_profile_history).setOnClickListener(v ->
                    openChild(new Intent(getActivity(), FogHubSessionsActivity.class), HISTORY));
            fields.findViewById(R.id.foghub_profile_edit).setOnClickListener(v -> forms.editProfile(user));
            fields.findViewById(R.id.foghub_profile_notifications).setOnClickListener(v -> forms.notifications());
            fields.findViewById(R.id.foghub_profile_refresh).setOnClickListener(v -> refreshView.start());
            fields.findViewById(R.id.foghub_profile_logout).setOnClickListener(v -> signOut(owner, null));
        }
        TextView name = fields.findViewById(R.id.foghub_profile_name);
        View balance = fields.findViewById(R.id.foghub_profile_balance);
        int visibility = user == null ? View.GONE : View.VISIBLE;
        name.setVisibility(visibility);
        balance.setVisibility(visibility);
        fields.findViewById(R.id.foghub_profile_links).setVisibility(visibility);
        if (user != null) {
            name.setText(user.optString("login"));
            Long recent = FogHubBalancePreview.shared.recent(owner);
            String amount = FogHubDisplay.money(getActivity(), recent != null ? recent : user.optLong("balance"));
            ((TextView) balance.findViewById(R.id.foghub_profile_amount)).setText(amount);
            balance.setContentDescription(getString(R.string.foghub_balance, amount));
            if (tabVisible && !fields.isInTouchMode() && (previous == Page.EDIT || previous == Page.NOTIFICATIONS)) {
                fields.findViewById(previous == Page.EDIT ? R.id.foghub_profile_edit :
                        R.id.foghub_profile_notifications).requestFocus();
            }
        }
    }

    private void openChild(Intent intent, int request) {
        cancelProfileRefresh();
        childOwner = owner;
        startActivityForResult(intent, request);
    }

    @Override public void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != HISTORY && request != BALANCE) return;
        boolean sameOwner = childOwner != null && childOwner.equals(session.revision());
        childOwner = null;
        if (result == Activity.RESULT_CANCELED) return;
        if (result == Activity.RESULT_OK && data != null && sameOwner) {
            LinkedHashSet<Integer> changed = new LinkedHashSet<>();
            FogHubActivity.collectChangedPcs(changed, data.getIntArrayExtra(FogHubActivity.CHANGED_PCS));
            int id = data.getIntExtra(FogHubActivity.CHANGED_PC, 0);
            if (id > 0) changed.add(id);
            if (!changed.isEmpty()) ((Host) getActivity()).accountPcsChanged(FogHubActivity.pcIds(changed));
        }
        if (result == Activity.RESULT_OK && page == Page.PROFILE && user != null && token != null &&
                Objects.equals(owner, session.revision())) {
            if (!busy && (request != BALANCE || !showRecentBalance())) refresh();
            return;
        }
        // After process death the profile can still be loading when history returns a 401.
        cancelRequest();
        setBusy(false);
        token = null;
        user = null;
        pendingDraft = null;
        if (result == FogHubSessionsActivity.SIGN_IN_REQUIRED && data != null) {
            page(Page.PROFILE, null);
            signOut(data.getStringExtra(FogHubSessionsActivity.SESSION_REVISION), null);
        } else {
            openAccount();
        }
    }

    private void signOut(String expected, String message) {
        FogHubBalancePreview.shared.clear();
        cancelProfileRefresh();
        pendingDraft = null;
        run(null, () -> session.clearIfRevision(expected), cleared -> {
            token = null;
            user = null;
            childOwner = null;
            if (session.revision() != null) {
                openAccount();
                return;
            }
            owner = null;
            login();
            if (cleared && message != null) {
                error(message);
            }
        });
    }

    void request(Endpoint endpoint, JSONObject body, Result<JSONObject> done) {
        if (reloadChangedAccount()) return;
        if ((!tabVisible || !started) && (endpoint == Endpoint.ME || endpoint == Endpoint.NOTIFICATIONS)) {
            resumeRead = true;
            return;
        }
        String expected = owner;
        String bearer = endpoint.authenticated ? token : null;
        int sequence = generation;
        run(endpoint, () -> {
            Call call = FogHubApi.get().call(endpoint, bearer, body);
            inFlight = call;
            try {
                if (sequence != generation || !Objects.equals(expected, session.revision())) {
                    throw new IOException("Request cancelled");
                }
                return FogHubApi.parse(call.execute());
            } finally {
                inFlight = null;
            }
        }, done);
    }

    private <T> void run(Endpoint endpoint, Work<T> work, Result<T> done) {
        Activity activity = getActivity();
        if (busy || activity == null || activity.isDestroyed() || activity.isFinishing()) {
            return;
        }
        int sequence = generation;
        activeEndpoint = endpoint;
        status.setVisibility(View.GONE);
        if (authNotice != null) authNotice.setVisibility(View.GONE);
        setBusy(true);
        worker.execute(() -> {
            try {
                T result = work.run();
                activity.runOnUiThread(() -> {
                    if (sequence != generation || activity.isFinishing()) {
                        return;
                    }
                    setBusy(false);
                    if (endpoint != null && reloadChangedAccount()) return;
                    try {
                        done.accept(result);
                    } catch (JSONException invalid) {
                        error(getString(R.string.foghub_invalid_response));
                    }
                });
            } catch (IOException failure) {
                activity.runOnUiThread(() -> {
                    if (sequence != generation || activity.isFinishing()) {
                        return;
                    }
                    setBusy(false);
                    if (reloadChangedAccount()) return;
                    if (failure instanceof ApiException) {
                        ApiException api = (ApiException) failure;
                        if (api.status == 401 && endpoint.authenticated) {
                            signOut(owner, api.getMessage());
                            return;
                        }
                        if (api.status == 429 && endpoint == Endpoint.LOGIN_2FA) {
                            login();
                        }
                        boolean invalidResponse = api.status >= 200 && api.status < 300;
                        if (invalidResponse && endpoint == Endpoint.UPDATE_NOTIFICATIONS) {
                            // The write may have succeeded. Retry by reading the current settings.
                            page(Page.NOTIFICATIONS, this::profile);
                        }
                        if (invalidResponse || !showFieldError(fields, api)) {
                            error(invalidResponse ? getString(R.string.foghub_invalid_response) : api.getMessage());
                        }
                    } else {
                        error(getString(endpoint == null ? R.string.foghub_storage_error : R.string.foghub_request_failed));
                    }
                    if (page == Page.NOTIFICATIONS && fields.getChildCount() == 0) {
                        button(R.string.foghub_retry, forms::notifications);
                    } else if (endpoint == null && fields.getChildCount() == 0) {
                        button(R.string.foghub_retry, this::openAccount);
                    }
                });
            }
        });
    }

    private void setBusy(boolean active) {
        busy = active;
        if (!active) fields.setVisibility(View.VISIBLE);
        refreshView.setBusy(active);
        boolean keepProfile = readingLoadedProfile();
        progress.setVisibility(active && !keepProfile && !refreshView.isRefreshing() ? View.VISIBLE : View.GONE);
        if (!keepProfile) enableControls(fields, !active, refreshView.isRefreshing());
    }

    private boolean readingLoadedProfile() {
        return activeEndpoint == Endpoint.ME && page == Page.PROFILE && user != null;
    }

    private void cancelProfileRefresh() {
        if (busy && readingLoadedProfile()) {
            cancelRequest();
            setBusy(false);
        }
    }

    private void enableControls(View view, boolean enabled, boolean refreshing) {
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                enableControls(group.getChildAt(i), enabled, refreshing);
            }
        }
        if (page == Page.PROFILE && activeEndpoint == Endpoint.ME &&
                (view instanceof Button || view.getId() == R.id.foghub_profile_balance)) {
            // Disabling a focused View clears its D-pad focus while the balance refreshes.
            view.setClickable(enabled);
        } else if (view.isClickable() && !(refreshing && (view instanceof EditText || view instanceof CompoundButton))) {
            view.setEnabled(enabled);
        }
    }

    void page(Page next, Runnable parent) {
        cancelProfileRefresh();
        View focused = fields.findFocus();
        if (tabVisible && focused instanceof EditText) {
            ((InputMethodManager) getActivity().getSystemService(Activity.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(
                    focused.getWindowToken(), 0);
        }
        back = parent;
        page = next;
        forms.leave();
        refreshView.setAction(token != null && (next == Page.PROFILE || next == Page.EDIT || next == Page.NOTIFICATIONS)
                ? this::readCurrent : null);
        updateChrome();
        fields.removeAllViews();
        authNotice = null;
        draftFields.clear();
        status.setVisibility(View.GONE);
        scroll.scrollTo(0, 0);
    }

    boolean isRoot() {
        return page == null || page == Page.LOGIN || page == Page.PROFILE;
    }

    private void updateChrome() {
        if (tabVisible && page != null) ((Host) getActivity()).accountPageChanged(page.title, isRoot());
    }

    EditText field(String key, int label, int inputType, String initial) {
        View row = getActivity().getLayoutInflater().inflate(R.layout.foghub_auth_field, fields, false);
        EditText input = row.findViewById(R.id.foghub_auth_input);
        input.setId(View.generateViewId());
        input.setTag(key);
        input.setInputType(inputType);
        input.setText(initial);
        TextView caption = row.findViewById(R.id.foghub_auth_label);
        caption.setText(label);
        caption.setLabelFor(input.getId());
        if (passwordHint(input)) {
            TextView hint = row.findViewById(R.id.foghub_auth_hint);
            hint.setText(R.string.foghub_password_length);
            hint.setVisibility(View.VISIBLE);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if ("login".equals(key)) input.setAutofillHints(View.AUTOFILL_HINT_USERNAME);
            else if ("password".equals(key)) input.setAutofillHints(page == Page.LOGIN ? View.AUTOFILL_HINT_PASSWORD : "newPassword");
            else if ("token".equals(key) || "code".equals(key)) input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        FogHubCatalog.enableTvKeyboard(input);
        fields.addView(row);
        return input;
    }

    private boolean passwordHint(TextView input) {
        return "password".equals(input.getTag()) && (page == Page.REGISTER || page == Page.RESET);
    }

    private boolean showFieldError(View view, ApiException failure) {
        if (view instanceof TextView field && field.getTag() instanceof String key) {
            String message = failure.fieldError(key);
            if (message != null) {
                fieldError(field, message);
                return true;
            }
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (showFieldError(group.getChildAt(i), failure)) return true;
            }
        }
        return false;
    }

    void fieldError(TextView field, String message) {
        if (field.getParent() instanceof View row && row.getId() == R.id.foghub_auth_row) {
            TextView hint = row.findViewById(R.id.foghub_auth_hint);
            hint.setText(message);
            hint.setTextColor(getResources().getColor(R.color.foghub_wallet_coral));
            hint.setVisibility(View.VISIBLE);
            if (!field.isActivated()) {
                field.setActivated(true);
                field.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                    @Override public void afterTextChanged(Editable s) {
                        field.removeTextChangedListener(this);
                        field.setActivated(false);
                        if (passwordHint(field)) {
                            hint.setTextColor(getResources().getColor(R.color.foghub_wallet_secondary));
                            hint.setText(R.string.foghub_password_length);
                        } else hint.setVisibility(View.GONE);
                    }
                });
            }
        } else field.setError(message);
        if (!tabVisible || !field.requestFocusFromTouch()) error(message);
    }

    void rememberText(String key, EditText field) {
        String initial = field.getText().toString();
        rememberText(key, field, () -> initial);
    }

    void rememberText(String key, EditText field, Supplier<String> initial) {
        if (restoring(page)) {
            field.setText(pendingDraft.getString(key, initial.get()));
        }
        draftFields.add(state -> {
            // Bound the activity's saved-state transaction even for an exceptionally large paste.
            if (field.length() <= 16384 && !initial.get().contentEquals(field.getText())) {
                state.putString(key, field.getText().toString());
            }
        });
    }

    CompoundButton check(String key, int label, boolean checked) {
        CompoundButton box = label == R.string.foghub_only_fh ?
                (CompoundButton) getActivity().getLayoutInflater().inflate(R.layout.foghub_auth_toggle, fields, false) : new CheckBox(getActivity());
        box.setText(label);
        box.setTag(key);
        rememberChecked(key, box, () -> checked);
        box.setMinHeight(dp(48));
        fields.addView(box);
        return box;
    }

    void rememberChecked(String key, CompoundButton box, BooleanSupplier initial) {
        boolean checked = initial.getAsBoolean();
        box.setChecked(restoring(page) ? pendingDraft.getBoolean(key, checked) : checked);
        draftFields.add(state -> {
            if (box.isChecked() != initial.getAsBoolean()) {
                state.putBoolean(key, box.isChecked());
            }
        });
    }

    private boolean restoring(Page target) {
        return pendingDraft != null && target.name().equals(pendingDraft.getString("page"));
    }

    private Page savedPage() {
        for (Page target : Page.values()) {
            if (restoring(target)) {
                return target;
            }
        }
        return Page.LOGIN;
    }

    void draftRestored() {
        pendingDraft = null;
    }

    @Override
    public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("changedOwner", owner);
        out.putString("childOwner", childOwner);
        if (pendingDraft != null) {
            out.putBundle("foghub.draft", pendingDraft);
            return;
        }
        if (page == null) return;
        Bundle draft = new Bundle();
        // A registration awaiting its reply may already have created the account.
        Page target = busy && activeEndpoint == Endpoint.REGISTER ? Page.LOGIN : page;
        draft.putString("page", target.name());
        if (user != null) {
            draft.putString("owner", user.optString("login"));
            draft.putString("revision", owner);
        }
        if (target == page) {
            for (Consumer<Bundle> save : draftFields) {
                save.accept(draft);
            }
        }
        out.putBundle("foghub.draft", draft);
    }

    void note(String text) {
        if (page == Page.LINK_SENT) {
            View card = getActivity().getLayoutInflater().inflate(R.layout.foghub_auth_link_sent, fields, false);
            ((TextView) card.findViewById(R.id.foghub_auth_link_message)).setText(text);
            fields.addView(card);
            return;
        }
        TextView view = new TextView(getActivity());
        view.setText(text);
        view.setTextSize(16);
        int padding = dp(14);
        if (page == Page.CHALLENGE || page == Page.PASSWORD_CHANGED) {
            view.setBackgroundResource(page == Page.CHALLENGE ? R.drawable.foghub_profile_group : R.drawable.foghub_wallet_hero);
            view.setTextColor(getResources().getColor(android.R.color.white));
            view.setCompoundDrawablesRelativeWithIntrinsicBounds(page == Page.PASSWORD_CHANGED ?
                    R.drawable.ic_foghub_wallet_check : R.drawable.ic_foghub_auth_shield, 0, 0, 0);
            view.setCompoundDrawablePadding(dp(12));
            view.setGravity(android.view.Gravity.CENTER_VERTICAL);
            view.setPadding(padding, padding, padding, padding);
        } else view.setPadding(0, dp(4), 0, 0);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.bottomMargin = padding;
        fields.addView(view, size);
    }

    void button(int label, Runnable action) {
        Button button = (Button) getActivity().getLayoutInflater().inflate(R.layout.foghub_auth_primary, fields, false);
        bindButton(button, label, action);
    }

    void link(int label, Runnable action) {
        Button link = new Button(getActivity(), null, android.R.attr.borderlessButtonStyle);
        link.setAllCaps(false);
        link.setMinHeight(dp(48));
        link.setBackgroundResource(R.drawable.foghub_navigation_item);
        if (label == R.string.foghub_terms) link.setTextColor(getResources().getColor(R.color.foghub_wallet_mint));
        bindButton(link, label, action);
    }

    private void bindButton(Button button, int label, Runnable action) {
        button.setText(label);
        button.setOnClickListener(v -> action.run());
        fields.addView(button);
    }

    void submitOnDone(EditText field, Runnable action) {
        field.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setOnEditorActionListener((v, id, event) -> {
            if (id != EditorInfo.IME_ACTION_DONE || busy) {
                return false;
            }
            action.run();
            return true;
        });
    }

    void error(String message) {
        View submit = fields.findViewById(R.id.foghub_auth_submit);
        if (submit != null && page != Page.PROFILE && page != Page.NOTIFICATIONS) {
            if (authNotice == null) {
                authNotice = (TextView) getActivity().getLayoutInflater().inflate(R.layout.foghub_auth_notice, fields, false);
                fields.addView(authNotice, fields.indexOfChild(submit));
            }
            authNotice.setText(message);
            authNotice.setVisibility(View.VISIBLE);
        } else {
            status.setText(message);
            status.setVisibility(View.VISIBLE);
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    boolean handleBack() {
        pendingDraft = null;
        if (busy && (activeEndpoint == Endpoint.ME || activeEndpoint == Endpoint.NOTIFICATIONS)) {
            cancelRequest();
            setBusy(false);
        }
        if (busy) {
            // Leaving a submit or keystore operation discards its form and any late UI result.
            cancelRequest();
            setBusy(false);
            page = null;
            back = null;
        }
        if (back == null) return false;
        back.run();
        return true;
    }

    void addRefreshMenu(Menu menu) {
        if (tabVisible && refreshView != null) refreshView.addMenu(menu);
    }

    private void cancelRequest() {
        generation++;
        Call call = inFlight;
        if (call != null) {
            call.cancel();
        }
    }

    @Override
    public void onDestroyView() {
        cancelRequest();
        draftFields.clear();
        forms.leave();
        page = null;
        back = null;
        token = null;
        user = null;
        authNotice = null;
        fields = null;
        scroll = null;
        progress = null;
        status = null;
        refreshView = null;
        busy = false;
        super.onDestroyView();
    }

    @Override public void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
