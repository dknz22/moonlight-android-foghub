package com.limelight.foghub;

import android.net.Uri;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.foghub.FogHubAccountFragment.Page;
import com.limelight.utils.HelpLauncher;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

final class FogHubForms {
    private static final int TEXT = InputType.TYPE_CLASS_TEXT;
    private static final int SECRET = TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
    private final FogHubAccountFragment account;
    private Form editor;

    FogHubForms(FogHubAccountFragment account) {
        this.account = account;
    }

    void leave() { editor = null; }

    void refreshFields(JSONObject latest) {
        if (editor == null) return;
        for (Consumer<JSONObject> update : editor.updates) update.accept(latest);
        editor.original = latest;
    }

    void register() {
        account.page(Page.REGISTER, account::login);
        Form form = new Form(null);
        form.login();
        form.password(R.string.foghub_password);
        account.link(R.string.foghub_terms, () ->
                HelpLauncher.launchUrl(account.getActivity(), "https://foghub.ru/site/reg#user-align"));
        CompoundButton rules = account.check("align", R.string.foghub_agree, false);
        rules.setOnCheckedChangeListener((button, checked) -> button.setError(null));
        form.bind("align", rules, () -> {
            if (!rules.isChecked()) {
                throw invalid(R.string.foghub_agree_required);
            }
            return true;
        });
        account.note(account.getString(R.string.foghub_optional_details));
        form.input("referral", R.string.foghub_referral, TEXT, text -> text.isEmpty() ? JSONObject.NULL : text);
        form.region();
        form.check("only_fh", R.string.foghub_only_fh, true);
        form.submit(R.string.foghub_register, body -> account.signIn(FogHubApi.Endpoint.REGISTER, body));
    }

    void recover() {
        account.page(Page.RECOVER, account::login);
        account.note(account.getString(R.string.foghub_recovery_help));
        Form form = new Form(null);
        EditText login = form.login();
        Runnable sendLink = form.submit(R.string.foghub_send_link, body -> account.request(FogHubApi.Endpoint.RESTORE, body,
                result -> confirmation(Page.LINK_SENT, result)));
        account.submitOnDone(login, sendLink);
        account.link(R.string.foghub_enter_token, this::reset);
    }

    void reset() {
        account.page(Page.RESET, this::recover);
        Form form = new Form(null);
        form.input("token", R.string.foghub_token_or_link, SECRET, value -> {
            String token = required(value.trim());
            Uri uri = Uri.parse(token);
            if ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())) {
                token = uri.isHierarchical() ? uri.getQueryParameter("token") : null;
                if (token == null || token.trim().isEmpty()) {
                    throw invalid(R.string.foghub_link_missing_token);
                }
            }
            return token;
        });
        EditText password = form.password(R.string.foghub_new_password);
        Runnable changePassword = form.submit(R.string.foghub_set_password, body -> account.request(FogHubApi.Endpoint.CHANGE_PASSWORD, body,
                result -> confirmation(Page.PASSWORD_CHANGED, result)));
        account.submitOnDone(password, changePassword);
    }

    void confirmation(Page page, JSONObject result) {
        account.page(page, account::login);
        boolean linkSent = page == Page.LINK_SENT;
        int fallback = linkSent ? R.string.foghub_link_sent : R.string.foghub_password_changed;
        Object message = result == null ? null : result.opt("message");
        account.note(message instanceof String && !((String) message).isEmpty() ?
                (String) message : account.getString(fallback));
        if (linkSent) {
            account.button(R.string.foghub_enter_token, this::reset);
        } else {
            account.button(R.string.foghub_return_login, account::login);
        }
    }

    void editProfile(JSONObject user) {
        account.page(Page.EDIT, account::profile);
        Form form = settings(user, R.layout.foghub_edit_profile);
        form.region();
        form.check("resume", R.string.foghub_resume);
        form.check("only_fh", R.string.foghub_only_fh);
        form.check("with_2fa", R.string.foghub_with_2fa);
        form.number("interval", R.string.foghub_interval, false);
        form.password(R.string.foghub_optional_password);
        form.submit(R.string.foghub_save_changes, body -> {
            if (body.length() == 0) {
                account.profile();
                return;
            }
            account.request(FogHubApi.Endpoint.UPDATE, body, result -> account.showUser(result.getJSONObject("user")));
        });
    }

    void notifications() {
        account.page(Page.NOTIFICATIONS, account::profile);
        refreshNotifications();
    }

    void refreshNotifications() {
        account.request(FogHubApi.Endpoint.NOTIFICATIONS, null, result -> {
            JSONObject latest = result.getJSONObject("notifications");
            if (editor != null) {
                refreshFields(latest);
                return;
            }
            // A retry button may remain from the initial read.
            account.page(Page.NOTIFICATIONS, account::profile);
            Form form = settings(latest, R.layout.foghub_notifications);
            for (FogHubApi.NotificationFlag flag : FogHubApi.NotificationFlag.values()) {
                form.check(flag.key, flag.label);
            }
            form.submit(R.string.foghub_save_changes, body -> {
                if (body.length() == 0) {
                    account.profile();
                    return;
                }
                account.request(FogHubApi.Endpoint.UPDATE_NOTIFICATIONS, body, updated -> account.profile());
            });
            account.draftRestored();
        });
    }

    private Form settings(JSONObject original, int layout) {
        ViewGroup container = account.getView().findViewById(R.id.foghub_fields);
        account.getActivity().getLayoutInflater().inflate(layout, container);
        editor = new Form(original, container);
        return editor;
    }

    private IllegalArgumentException invalid(int message) {
        return new IllegalArgumentException(account.getString(message));
    }

    private String required(String value) {
        if (value.isEmpty()) {
            throw invalid(R.string.foghub_field_required);
        }
        return value;
    }

    private interface Field {
        boolean collect(Map<String, Object> body);
    }

    // Java null omits a field. JSON null clears a previously populated field.
    static Object submittedValue(String previous, String text, Function<String, Object> parse) {
        if (text.equals(previous)) {
            return null;
        }
        Object value = parse.apply(text);
        if (value == JSONObject.NULL) {
            return previous == null || previous.isEmpty() ? null : value;
        }
        return value.toString().equals(previous) ? null : value;
    }

    private final class Form {
        private JSONObject original;
        private final ViewGroup settings;
        private final List<Field> fields = new ArrayList<>();
        private final List<Consumer<JSONObject>> updates = new ArrayList<>();

        Form(JSONObject original) {
            this(original, null);
        }

        Form(JSONObject original, ViewGroup settings) {
            this.original = original;
            this.settings = settings;
        }

        void bind(String key, TextView view, Supplier<Object> read) {
            fields.add(body -> {
                try {
                    Object value = read.get();
                    if (value != null) {
                        body.put(key, value);
                    }
                    return true;
                } catch (IllegalArgumentException invalid) {
                    account.fieldError(view, invalid.getMessage());
                    return false;
                }
            });
        }

        EditText input(String key, int label, int type, Function<String, Object> parse) {
            Supplier<String> initial = () -> original == null || type == SECRET || original.isNull(key)
                    ? "" : original.optString(key);
            EditText field;
            if (settings == null) {
                field = account.field(key, label, type, initial.get());
            } else {
                field = settings.findViewWithTag(key);
                field.setText(initial.get());
                FogHubCatalog.enableTvKeyboard(field);
            }
            if (type != SECRET) {
                account.rememberText(key, field, initial);
                if (original != null) updates.add(latest -> {
                    String next = latest.isNull(key) ? "" : latest.optString(key);
                    if (initial.get().contentEquals(field.getText()) && !next.contentEquals(field.getText())) {
                        field.setText(next);
                    }
                });
            }
            bind(key, field, () -> submittedValue(original == null ? null : initial.get(), field.getText().toString(), parse));
            return field;
        }

        EditText login() {
            return input("login", R.string.foghub_login_label, TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
                    text -> required(text.trim()));
        }

        EditText password(int label) {
            return input("password", label, SECRET, text -> {
                int length = text.codePointCount(0, text.length());
                if (length < 8 || length > 20) {
                    throw invalid(R.string.foghub_password_length);
                }
                return text;
            });
        }

        void region() {
            number("region", R.string.foghub_region, true);
        }

        void number(String key, int label, boolean nullable) {
            EditText field = input(key, label, TEXT, text -> {
                String digits = text.trim();
                if (nullable && digits.isEmpty()) {
                    return JSONObject.NULL;
                }
                try {
                    return Long.parseLong(required(digits));
                } catch (NumberFormatException e) {
                    throw invalid(R.string.foghub_integer_required);
                }
            });
            // A numeric key listener silently strips characters from pasted values (e.g. "1.5" becomes "15").
            field.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        }

        void check(String key, int label) {
            check(key, label, original.optBoolean(key));
        }

        void check(String key, int label, boolean initial) {
            CompoundButton field;
            if (settings == null) {
                field = account.check(key, label, initial);
            } else {
                field = settings.findViewWithTag(key);
                account.rememberChecked(key, field, () -> original.optBoolean(key));
            }
            field.setOnCheckedChangeListener((button, checked) -> button.setError(null));
            if (original != null) updates.add(latest -> {
                if (field.isChecked() == original.optBoolean(key)) field.setChecked(latest.optBoolean(key));
            });
            bind(key, field, () -> original != null && original.optBoolean(key) == field.isChecked() ? null : field.isChecked());
        }

        Runnable submit(int label, Consumer<JSONObject> send) {
            Runnable submit = () -> {
                Map<String, Object> values = new LinkedHashMap<>();
                for (Field field : fields) {
                    if (!field.collect(values)) {
                        return;
                    }
                }
                send.accept(new JSONObject(values));
            };
            if (settings == null) account.button(label, submit);
            else settings.findViewById(R.id.foghub_form_save).setOnClickListener(v -> submit.run());
            return submit;
        }
    }
}
