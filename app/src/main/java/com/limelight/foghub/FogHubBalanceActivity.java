package com.limelight.foghub;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Patterns;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.limelight.R;
import com.limelight.foghub.FogHubApi.ApiException;
import com.limelight.foghub.FogHubApi.Endpoint;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;

public final class FogHubBalanceActivity extends FogHubScreenActivity {
    private enum Screen { BALANCE, PLANS, CHECKOUT }

    private static final String TOP_UP = "foghub.topUp";
    private static final int PAYMENT_BROWSER = 20;
    private Screen screen;
    private Long balance;
    private String balanceError;
    private JSONObject operations;
    private int number = 1, type, planId, notice;
    private final String[] typeNames = new String[3];
    private LocalDate date;
    private EditText email;
    private String emailDraft = "", checkoutUrl;
    private int invoiceAmount;
    private boolean creatingPayment, browsing, amountChanged;

    static Intent open(Context context, boolean topUp) {
        return new Intent(context, FogHubBalanceActivity.class).putExtra(TOP_UP, topUp);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        screen = getIntent().getBooleanExtra(TOP_UP, false) ? Screen.PLANS : Screen.BALANCE;
        if (state != null) {
            screen = Screen.valueOf(state.getString("balanceScreen", screen.name()));
            number = state.getInt("operationPage", 1);
            type = state.getInt("operationType");
            if (state.containsKey("operationDate")) date = LocalDate.parse(state.getString("operationDate"));
            planId = state.getInt("plan");
            emailDraft = state.getString("receiptEmail", "");
            creatingPayment = state.getBoolean("creatingPayment");
            browsing = state.getBoolean("browsing");
            notice = state.getInt("balanceNotice");
            amountChanged = state.getBoolean("amountChanged");
            invoiceAmount = state.getInt("invoiceAmount");
            checkoutUrl = (String) getLastNonConfigurationInstance();
            if (screen == Screen.CHECKOUT && checkoutUrl == null && !browsing) {
                screen = Screen.BALANCE;
                notice = R.string.foghub_payment_returned;
            }
        }
        setResult(RESULT_OK);
    }

    @Override void reload() {
        if (browsing) return;
        if (creatingPayment) {
            // A cancelled or interrupted POST may already have reached the payment provider.
            creatingPayment = false;
            screen = Screen.BALANCE;
            notice = R.string.foghub_payment_uncertain;
        }
        switch (screen) {
            case BALANCE -> loadBalance();
            case PLANS -> loadPlans();
            case CHECKOUT -> showCheckout();
        }
    }

    @Override void unauthorized(Endpoint attempted) {
        if (attempted == Endpoint.PAY) creatingPayment = false;
    }

    private void loadBalance() {
        balanceError = null;
        TextView amount = showBalance(false);
        request(Endpoint.ME, null, null, data -> {
            JSONObject user = data.optJSONObject("user");
            Object value = user.opt("balance");
            if (!(value instanceof Long || value instanceof Integer)) {
                balanceUnavailable(getString(R.string.foghub_invalid_response));
                return;
            }
            balance = ((Number) value).longValue();
            amount.setText(FogHubDisplay.money(this, balance));
            loadOperations(number);
        }, error -> balanceUnavailable(errorText(error)));
    }

    private void balanceUnavailable(String reason) {
        balance = null;
        balanceError = reason;
        showBalance(false);
        loadOperations(number);
    }

    private void loadOperations(int wanted) {
        request(Endpoint.OPERATIONS, FogHubBalance.operationsQuery(wanted, type, date), null, data -> {
            operations = data;
            boolean turningPage = wanted != number && !fields.isInTouchMode();
            number = data.optJSONObject("_meta").optInt("currentPage", 1);
            showBalance(turningPage);
        }, error -> {
            showBalance(false);
            message(errorText(error));
            button(getString(R.string.foghub_retry), () -> loadOperations(wanted));
        });
    }

    private TextView showBalance(boolean focusFirstOperation) {
        View focused = getCurrentFocus();
        boolean returnToFilters = focused != null && focused.getId() == R.id.foghub_open_filters;
        page(R.string.foghub_balance_title);
        if (notice != 0) note(getString(notice));
        note(getString(R.string.foghub_balance_amount));
        TextView amount = note(balance == null ? getString(R.string.foghub_value_unknown) : FogHubDisplay.money(this, balance));
        amount.setTextSize(32);
        if (balanceError != null) {
            note(balanceError);
            button(getString(R.string.foghub_balance_refresh), this::loadBalance);
        }
        primary(getString(R.string.foghub_top_up), () -> {
            screen = Screen.PLANS;
            notice = 0;
            loadPlans();
        });
        Button filter = button(getString(R.string.foghub_operations), this::chooseFilter);
        filter.setId(R.id.foghub_open_filters);
        filter.setContentDescription(getString(R.string.foghub_filters));
        filter.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        filter.setTextSize(18);
        filter.setMinHeight(dp(48));
        filter.setPaddingRelative(dp(8), 0, dp(8), 0);
        filter.setBackgroundResource(R.drawable.foghub_navigation_item);
        filter.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_foghub_filters, 0);
        if (returnToFilters && !filter.isInTouchMode()) filter.requestFocus();
        if (type != 0 || date != null) {
            note(FogHubDisplay.details(type == 0 ? "" : typeName(type), date == null ? "" : displayDate(date)));
        }
        if (operations != null) {
            JSONArray items = operations.optJSONArray("items");
            if (items.length() == 0) note(getString(R.string.foghub_operations_empty));
            for (int i = 0; i < items.length(); i++) {
                View row = addOperation(items.optJSONObject(i));
                if (focusFirstOperation && i == 0) row.requestFocus();
            }
            pagination(number, operations.optJSONObject("_meta").optInt("pageCount"), this::loadOperations);
        }
        return amount;
    }

    private View addOperation(JSONObject item) {
        View row = getLayoutInflater().inflate(R.layout.foghub_session_row, fields, false);
        int kind = item.optInt("type");
        String title = FogHubDisplay.text(item, "type_text");
        if (!title.isEmpty() && kind >= 1 && kind <= 2) typeNames[kind] = title;
        ((TextView) row.findViewById(R.id.foghub_row_name)).setText(title.isEmpty() ? typeName(kind) : title);
        ((TextView) row.findViewById(R.id.foghub_row_details)).setText(FogHubDisplay.text(item, "date_in"));
        String description = FogHubDisplay.text(item, "description");
        FogHubDisplay.setOptional(row.findViewById(R.id.foghub_session_state), description.equals(title) ? null : description);
        long value = item.optLong("value");
        TextView amount = row.findViewById(R.id.foghub_row_rate);
        amount.setText((value > 0 ? "+" : "") + FogHubDisplay.money(this, value));
        if (value > 0) amount.setTextColor(FogHubDisplay.accent(this));
        row.setFocusable(true);
        row.setBackgroundResource(R.drawable.foghub_navigation_item);
        fields.addView(row);
        return row;
    }

    private String typeName(int key) {
        if (key == 0) return getString(R.string.foghub_history_any);
        return key >= 1 && key <= 2 && typeNames[key] != null ? typeNames[key]
                : getString(R.string.foghub_operation_type_number, key);
    }

    private String displayDate(LocalDate value) {
        return value.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(getResources().getConfiguration().locale));
    }

    private void chooseFilter() {
        String[] options = {getString(R.string.foghub_operation_type) + " · " + typeName(type),
                getString(R.string.foghub_operation_date) + " · " +
                        (date == null ? getString(R.string.foghub_history_any) : displayDate(date)),
                getString(R.string.foghub_filter_reset)};
        new AlertDialog.Builder(this).setTitle(R.string.foghub_filters).setItems(options, (dialog, index) -> {
            if (index == 0) {
                String[] types = {typeName(0), typeName(1), typeName(2)};
                new AlertDialog.Builder(this).setTitle(R.string.foghub_operation_type)
                        .setSingleChoiceItems(types, type, (choices, selected) -> {
                            choices.dismiss();
                            applyFilters(selected, date);
                        }).setNegativeButton(android.R.string.cancel, null).show();
            } else if (index == 1) {
                LocalDate initial = date == null ? LocalDate.now() : date;
                DatePickerDialog picker = new DatePickerDialog(this,
                        (view, year, month, day) -> applyFilters(type, LocalDate.of(year, month + 1, day)),
                        initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth());
                if (date != null) picker.setButton(DatePickerDialog.BUTTON_NEUTRAL, getString(R.string.foghub_filter_reset),
                        (dialogView, which) -> applyFilters(type, null));
                picker.show();
            } else applyFilters(0, null);
        }).setNegativeButton(android.R.string.cancel, null).show();
    }

    private void applyFilters(int newType, LocalDate newDate) {
        type = newType;
        date = newDate;
        number = 1;
        operations = null;
        loadBalance();
    }

    private void rememberEmail() {
        if (email != null) emailDraft = email.getText().toString();
    }

    private void loadPlans() {
        rememberEmail();
        email = null;
        page(R.string.foghub_top_up_title);
        request(Endpoint.PLANS, null, null, data -> showPlans(data.optJSONArray("items")), error -> {
            message(errorText(error));
            button(getString(R.string.foghub_retry), this::loadPlans);
        });
    }

    private String rubles(int amount) {
        return FogHubDisplay.money(this, amount * 100L);
    }

    private void showPlans(JSONArray plans) {
        page(R.string.foghub_top_up_title);
        if (plans.length() == 0) {
            note(getString(R.string.foghub_plans_empty));
            if (planId == View.NO_ID) message(getString(R.string.foghub_plan_changed));
            return;
        }
        note(getString(R.string.foghub_plans_choose)).setTextSize(20);
        RadioGroup choices = new RadioGroup(this);
        fields.addView(choices);
        int initial = View.NO_ID;
        for (int i = 0; i < plans.length(); i++) {
            JSONObject plan = plans.optJSONObject(i);
            RadioButton radio = new RadioButton(this);
            radio.setId(View.generateViewId());
            radio.setTag(plan);
            int bonus = plan.optInt("bonus");
            String extra = bonus == 0 ? getString(R.string.foghub_plan_no_bonus)
                    : getString(R.string.foghub_plan_bonus, rubles(bonus));
            radio.setText(rubles(plan.optInt("price")) + " · " + extra);
            radio.setMinHeight(dp(48));
            choices.addView(radio);
            if (plan.optInt("id") == planId || planId == 0 && i == 0) initial = radio.getId();
        }
        TextView description = note("");
        TextView caption = note(getString(R.string.foghub_receipt_email));
        email = new EditText(this);
        email.setId(R.id.foghub_receipt_input);
        caption.setLabelFor(email.getId());
        email.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        email.setSingleLine(true);
        email.setImeOptions(EditorInfo.IME_ACTION_DONE);
        email.setFilters(new InputFilter[]{new InputFilter.LengthFilter(254)});
        email.setSaveEnabled(false);
        email.setText(emailDraft);
        FogHubCatalog.enableTvKeyboard(email);
        fields.addView(email);
        TextView due = note("");
        Button pay = primary(getString(R.string.foghub_pay), () -> {
            RadioButton selected = choices.findViewById(choices.getCheckedRadioButtonId());
            if (selected != null) createPayment((JSONObject) selected.getTag(), plans);
        });
        pay.setEnabled(false);
        choices.setOnCheckedChangeListener((group, id) -> {
            RadioButton selected = group.findViewById(id);
            if (selected == null) return;
            JSONObject plan = (JSONObject) selected.getTag();
            message(null);
            planId = plan.optInt("id");
            String title = FogHubDisplay.text(plan, "title");
            FogHubDisplay.setOptional(description, title.isEmpty() ? FogHubDisplay.text(plan, "name") : title);
            due.setText(getString(R.string.foghub_amount_due) + "  " + rubles(plan.optInt("price")));
            pay.setEnabled(true);
        });
        if (initial != View.NO_ID) choices.check(initial);
        else message(getString(R.string.foghub_plan_changed));
    }

    private void createPayment(JSONObject plan, JSONArray plans) {
        if (busy() || creatingPayment) return;
        rememberEmail();
        if (!emailDraft.trim().isEmpty() && !Patterns.EMAIL_ADDRESS.matcher(emailDraft.trim()).matches()) {
            email.setError(getString(R.string.foghub_email_invalid));
            email.requestFocus();
            return;
        }
        email = null;
        page(R.string.foghub_top_up_title);
        int price = plan.optInt("price");
        FogHubDisplay.row(fields, R.string.foghub_amount_due, rubles(price));
        creatingPayment = true;
        request(Endpoint.PAY, null, FogHubBalance.paymentBody(plan.optInt("id"), emailDraft), data -> {
            creatingPayment = false;
            checkoutUrl = FogHubBalance.checkoutLink(data);
            if (checkoutUrl == null) {
                openBalance(R.string.foghub_payment_no_link);
                return;
            }
            invoiceAmount = data.optInt("amount");
            amountChanged = invoiceAmount != price;
            screen = Screen.CHECKOUT;
            if (amountChanged || getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK)) showCheckout();
            else openBrowser();
        }, error -> paymentFailed(error, plans));
    }

    private void paymentFailed(IOException error, JSONArray plans) {
        creatingPayment = false;
        if (error instanceof ApiException api && api.status == 404) {
            planId = View.NO_ID;
            loadPlans();
        } else if (error instanceof ApiException api && (api.status == 400 || api.status == 422)) {
            showPlans(plans);
            message(errorText(error));
            String emailError = api.fieldError("email");
            if (emailError != null && email != null) {
                email.setError(emailError);
                email.requestFocus();
            }
        } else openBalance(R.string.foghub_payment_uncertain);
    }

    private void showCheckout() {
        page(R.string.foghub_top_up_title);
        if (amountChanged) note(getString(R.string.foghub_payment_amount_changed));
        FogHubDisplay.row(fields, R.string.foghub_amount_due, rubles(invoiceAmount));
        try {
            Bitmap qr = paymentCode(checkoutUrl);
            note(getString(R.string.foghub_payment_qr));
            ImageView image = new ImageView(this);
            BitmapDrawable drawable = new BitmapDrawable(getResources(), qr);
            drawable.setFilterBitmap(false);
            image.setImageDrawable(drawable);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            fields.addView(image, -1, dp(212));
        } catch (WriterException oversized) {
            note(getString(R.string.foghub_payment_no_qr));
        }
        button(getString(R.string.foghub_payment_open), this::openBrowser);
        primary(getString(R.string.foghub_balance_refresh), () -> openBalance(R.string.foghub_payment_returned));
    }

    private static Bitmap paymentCode(String link) throws WriterException {
        BitMatrix matrix = new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0);
        int size = matrix.getWidth();
        int[] pixels = new int[size * size];
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) pixels[y * size + x] = matrix.get(x, y) ? Color.BLACK : Color.WHITE;
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888);
    }

    private void openBrowser() {
        if (browsing) return;
        try {
            browsing = true;
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(checkoutUrl)).addCategory(Intent.CATEGORY_BROWSABLE);
            startActivityForResult(intent, PAYMENT_BROWSER);
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            browsing = false;
            showCheckout();
            message(getString(R.string.foghub_payment_no_browser));
        }
    }

    private void openBalance(int feedback) {
        screen = Screen.BALANCE;
        checkoutUrl = null;
        notice = feedback;
        number = 1;
        type = 0;
        date = null;
        operations = null;
        loadBalance();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PAYMENT_BROWSER) {
            browsing = false;
            openBalance(R.string.foghub_payment_returned);
        }
    }

    @Override void back() {
        if (creatingPayment) {
            creatingPayment = false;
            openBalance(R.string.foghub_payment_uncertain);
        } else if (screen == Screen.CHECKOUT) openBalance(R.string.foghub_payment_returned);
        else if (screen == Screen.PLANS && !getIntent().getBooleanExtra(TOP_UP, false)) {
            screen = Screen.BALANCE;
            loadBalance();
        } else super.back();
    }

    @Override public Object onRetainNonConfigurationInstance() {
        // Keep a checkout link across rotation without putting the provider's private URL in saved state.
        return checkoutUrl;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        rememberEmail();
        out.putString("balanceScreen", screen.name());
        out.putInt("operationPage", number);
        out.putInt("operationType", type);
        if (date != null) out.putString("operationDate", date.toString());
        out.putInt("plan", planId);
        out.putString("receiptEmail", emailDraft);
        out.putInt("balanceNotice", notice);
        out.putBoolean("creatingPayment", creatingPayment);
        out.putBoolean("browsing", browsing);
        out.putInt("invoiceAmount", invoiceAmount);
        out.putBoolean("amountChanged", amountChanged);
    }
}
