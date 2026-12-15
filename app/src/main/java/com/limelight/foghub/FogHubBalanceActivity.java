package com.limelight.foghub;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Patterns;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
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
    private static final int FOCUS_RECEIPT = -1, FOCUS_PAY = -2;
    private Screen screen;
    private Long balance;
    private String balanceError;
    private Integer operationPageCount;
    private ListView ledgerList;
    private FogHubOperationAdapter ledgerAdapter;
    private View ledgerHeader, ledgerFooter;
    private boolean readingBalance, focusFilteredOperations;
    private int number = 1, type, planId, notice;
    private LocalDate date;
    private String emailDraft = "", checkoutUrl;
    private String receiptServerError;
    private int formFocus, receiptStart = -1, receiptEnd = -1;
    private int invoiceAmount;
    private boolean creatingPayment, browsing, amountChanged, checkingInvoice;

    static Intent open(Context context, boolean topUp) {
        return new Intent(context, FogHubBalanceActivity.class).putExtra(TOP_UP, topUp);
    }

    @Override int contentLayout() {
        return R.layout.foghub_wallet;
    }

    private void walletPage(int title) {
        page(title);
        boolean ledger = title == R.string.foghub_balance_title;
        if (!ledger) checkingInvoice = false;
        scroll.setVisibility(ledger ? View.GONE : View.VISIBLE);
        findViewById(R.id.foghub_wallet_list).setVisibility(ledger ? View.VISIBLE : View.GONE);
        LinearLayout footer = findViewById(R.id.foghub_wallet_footer);
        footer.removeAllViews();
        footer.setVisibility(View.GONE);
        clearFeedback();
    }

    private LinearLayout walletFooter() {
        LinearLayout footer = findViewById(R.id.foghub_wallet_footer);
        footer.setVisibility(View.VISIBLE);
        return footer;
    }

    private void clearFeedback() {
        findViewById(R.id.foghub_wallet_feedback).setVisibility(View.GONE);
    }

    private void feedback(String title, String detail, int actionLabel, Runnable action) {
        FogHubDisplay.setOptional(findViewById(R.id.foghub_wallet_feedback_title), title);
        message(detail);
        Button button = findViewById(R.id.foghub_wallet_feedback_action);
        button.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null) button.setText(actionLabel);
        button.setOnClickListener(action == null ? null : v -> { if (!busy()) action.run(); });
        findViewById(R.id.foghub_wallet_feedback).setVisibility(View.VISIBLE);
    }

    private void showPaymentNotice() {
        boolean firstAppearance = findViewById(R.id.foghub_wallet_feedback).getVisibility() != View.VISIBLE;
        boolean uncertain = notice == R.string.foghub_payment_uncertain;
        String title = null;
        if (uncertain) title = getString(R.string.foghub_wallet_invoice_unknown);
        else if (notice == R.string.foghub_payment_no_link) title = getString(R.string.foghub_wallet_no_checkout);
        feedback(title, getString(uncertain ? R.string.foghub_wallet_check_before_paying : notice),
                R.string.foghub_balance_refresh, () -> {
                    checkingInvoice = true;
                    loadBalance();
                });
        View action = findViewById(R.id.foghub_wallet_feedback_action);
        if (firstAppearance && !action.isInTouchMode()) action.requestFocus();
    }

    private void finishInvoiceCheck() {
        if (checkingInvoice && balanceError == null) {
            notice = 0;
            clearFeedback();
        }
        checkingInvoice = false;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        screen = getIntent().getBooleanExtra(TOP_UP, false) ? Screen.PLANS : Screen.BALANCE;
        if (screen == Screen.PLANS) FogHubBalancePreview.shared.clear();
        if (state != null) {
            screen = Screen.valueOf(state.getString("balanceScreen", screen.name()));
            number = state.getInt("operationPage", 1);
            type = state.getInt("operationType");
            if (state.containsKey("operationDate")) date = LocalDate.parse(state.getString("operationDate"));
            planId = state.getInt("plan");
            emailDraft = state.getString("receiptEmail", "");
            receiptServerError = state.getString("receiptServerError");
            formFocus = state.getInt("formFocus");
            receiptStart = state.getInt("receiptStart", -1);
            receiptEnd = state.getInt("receiptEnd", -1);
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
            openBalance(R.string.foghub_payment_uncertain);
            return;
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
        // Only a normal first opening may reuse a recently displayed amount.
        // Pull-to-refresh, retries and all payment returns always check the server.
        Long recent = ledgerList == null && notice == 0 && !checkingInvoice
                ? FogHubBalancePreview.shared.recent(screenOwner()) : null;
        if (ledgerList == null || ledgerList.getVisibility() != View.VISIBLE) {
            walletPage(R.string.foghub_balance_title);
            if (ledgerList == null) createLedger();
        } else if (busy()) cancelRequest();
        if (notice == 0) clearFeedback();
        else showPaymentNotice();
        if (operationPageCount == null) resetOperations();
        if (recent != null) {
            balance = recent;
            showBalanceHeader();
            loadOperations(number);
            return;
        }
        FogHubBalancePreview.shared.clear();
        showBalanceHeader();
        readingBalance = true;
        request(Endpoint.ME, null, null, data -> {
            JSONObject user = data.optJSONObject("user");
            Object value = user == null ? null : user.opt("balance");
            if (value instanceof Integer || value instanceof Long) {
                receivedBalance(((Number) value).longValue(), null);
            } else {
                receivedBalance(null, getString(R.string.foghub_invalid_response));
            }
        }, error -> receivedBalance(null, errorText(error)));
        showLedgerFooter(null, number);
    }

    private void receivedBalance(Long value, String error) {
        readingBalance = false;
        if (value != null) FogHubBalancePreview.shared.show(screenOwner(), value);
        balance = value;
        balanceError = error;
        showBalanceHeader();
        loadOperations(number);
    }

    private void loadOperations(int wanted) {
        request(Endpoint.OPERATIONS, FogHubBalance.operationsQuery(wanted, type, date), null, data -> {
            boolean moveToFirst = wanted != number || focusFilteredOperations;
            JSONObject meta = data.optJSONObject("_meta");
            number = meta.optInt("currentPage");
            operationPageCount = meta.optInt("pageCount");
            ledgerAdapter.setItems(data.optJSONArray("items"));
            showFilterSummary();
            showLedgerFooter(null, number);
            if (moveToFirst) showFirstOperation();
            focusFilteredOperations = false;
            finishInvoiceCheck();
        }, error -> {
            checkingInvoice = false;
            showLedgerFooter(errorText(error), wanted);
        });
        showLedgerFooter(null, wanted);
    }

    private void createLedger() {
        ledgerList = findViewById(R.id.foghub_wallet_list);
        ledgerAdapter = new FogHubOperationAdapter(this);
        ledgerHeader = getLayoutInflater().inflate(R.layout.foghub_wallet_ledger_header, ledgerList, false);
        ledgerFooter = getLayoutInflater().inflate(R.layout.foghub_wallet_ledger_footer, ledgerList, false);
        ledgerHeader.findViewById(R.id.foghub_wallet_top_up).setOnClickListener(v -> {
            FogHubBalancePreview.shared.clear();
            screen = Screen.PLANS;
            notice = 0;
            loadPlans();
        });
        ledgerHeader.findViewById(R.id.foghub_open_filters).setOnClickListener(v -> chooseFilter());
        ledgerHeader.findViewById(R.id.foghub_wallet_balance_retry).setOnClickListener(v -> loadBalance());
        ledgerFooter.findViewById(R.id.foghub_wallet_page_previous).setOnClickListener(v -> loadOperations(number - 1));
        ledgerFooter.findViewById(R.id.foghub_wallet_page_next).setOnClickListener(v -> loadOperations(number + 1));
        ledgerList.setItemsCanFocus(true);
        ledgerList.addHeaderView(ledgerHeader);
        ledgerList.setAdapter(ledgerAdapter);
    }

    private void showBalanceHeader() {
        TextView amount = ledgerHeader.findViewById(R.id.foghub_wallet_balance_amount);
        amount.setText(balance == null ? getString(R.string.foghub_value_unknown) : FogHubDisplay.money(this, balance));
        FogHubDisplay.setOptional(ledgerHeader.findViewById(R.id.foghub_wallet_balance_error), balanceError);
        ledgerHeader.findViewById(R.id.foghub_wallet_balance_retry)
                .setVisibility(balanceError == null ? View.GONE : View.VISIBLE);
    }

    private void showFilterSummary() {
        String selection = FogHubDisplay.details(type == 0 ? "" : typeName(type), date == null ? "" : displayDate(date));
        FogHubDisplay.setOptional(ledgerHeader.findViewById(R.id.foghub_wallet_filter_summary), selection);
        ledgerHeader.findViewById(R.id.foghub_open_filters)
                .setContentDescription(FogHubDisplay.details(getString(R.string.foghub_filters), selection));
    }

    private void showLedgerFooter(String error, int wanted) {
        boolean empty = operationPageCount != null && ledgerAdapter.getCount() == 0;
        int last = operationPageCount == null ? 0 : operationPageCount;
        if (!empty && error == null && last < 2) {
            if (ledgerList.getFooterViewsCount() != 0) ledgerList.removeFooterView(ledgerFooter);
            return;
        }
        String status = error != null ? error : empty ? getString(R.string.foghub_operations_empty) : null;
        FogHubDisplay.setOptional(ledgerFooter.findViewById(R.id.foghub_wallet_operation_status), status);
        View retry = ledgerFooter.findViewById(R.id.foghub_wallet_operation_retry);
        retry.setVisibility(error == null ? View.GONE : View.VISIBLE);
        if (error != null) retry.setOnClickListener(v -> loadOperations(wanted));
        FogHubDisplay.setOptional(ledgerFooter.findViewById(R.id.foghub_wallet_page_number),
                last > 1 ? getString(R.string.foghub_history_page, number, last) : null);
        ledgerFooter.findViewById(R.id.foghub_wallet_page_actions).setVisibility(last > 1 ? View.VISIBLE : View.GONE);
        ledgerFooter.findViewById(R.id.foghub_wallet_page_previous).setEnabled(!busy() && number > 1);
        ledgerFooter.findViewById(R.id.foghub_wallet_page_next).setEnabled(!busy() && number < last);
        if (ledgerList.getFooterViewsCount() == 0) ledgerList.addFooterView(ledgerFooter);
    }

    private void resetOperations() {
        ledgerAdapter.setItems(null);
        ledgerList.setSelection(0);
        showFilterSummary();
    }

    private void showFirstOperation() {
        boolean empty = ledgerAdapter.getCount() == 0;
        int position = empty ? 0 : ledgerList.getHeaderViewsCount();
        if (!ledgerList.isInTouchMode()) {
            ledgerList.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                     int oldLeft, int oldTop, int oldRight, int oldBottom) {
                    ledgerList.removeOnLayoutChangeListener(this);
                    if (screen != Screen.BALANCE || ledgerList.isInTouchMode()) return;
                    View row = ledgerList.getChildAt(position - ledgerList.getFirstVisiblePosition());
                    View target = row == null ? null : row.findViewById(
                            empty ? R.id.foghub_open_filters : R.id.foghub_wallet_operation);
                    if (target != null) target.requestFocus();
                }
            });
        }
        ledgerList.setSelectionFromTop(position, 0);
    }

    private String typeName(int key) {
        return key == 0 ? getString(R.string.foghub_history_any) : ledgerAdapter.typeName(key);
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
        if (type == newType && java.util.Objects.equals(date, newDate)) return;
        type = newType;
        date = newDate;
        number = 1;
        operationPageCount = null;
        focusFilteredOperations = true;
        resetOperations();
        if (readingBalance && busy()) {
            showLedgerFooter(null, number);
            return;
        }
        if (busy()) cancelRequest();
        loadOperations(number);
    }

    private void rememberEmail() {
        EditText email = findViewById(R.id.foghub_receipt_input);
        if (email == null || !email.isEnabled()) return;
        emailDraft = email.getText().toString();
        receiptStart = email.getSelectionStart();
        receiptEnd = email.getSelectionEnd();
        View focus = getCurrentFocus();
        if (focus == email) formFocus = FOCUS_RECEIPT;
        else if (focus != null && focus.getId() == R.id.foghub_wallet_pay) formFocus = FOCUS_PAY;
        else if (focus instanceof RadioButton && focus.getTag() instanceof JSONObject plan) formFocus = plan.optInt("id");
        else formFocus = 0;
    }

    private void loadPlans() {
        rememberEmail();
        walletPage(R.string.foghub_top_up_title);
        request(Endpoint.PLANS, null, null, data -> showPlans(data.optJSONArray("items")),
                error -> feedback(getString(R.string.foghub_wallet_plans_failed), errorText(error),
                        R.string.foghub_retry, this::loadPlans));
    }

    private String rubles(long amount) {
        return FogHubDisplay.money(this, amount * 100L);
    }

    private void showPlans(JSONArray plans) {
        if (plans.length() == 0) {
            note(getString(R.string.foghub_plans_empty));
            if (planId != 0) feedback(null, getString(R.string.foghub_plan_changed), 0, null);
            return;
        }
        getLayoutInflater().inflate(R.layout.foghub_wallet_plans, fields);
        getLayoutInflater().inflate(R.layout.foghub_wallet_pay_footer, walletFooter());
        FogHubPlanGrid grid = findViewById(R.id.foghub_wallet_plan_grid);
        EditText email = findViewById(R.id.foghub_receipt_input);
        email.setText(emailDraft);
        int length = email.length();
        email.setSelection(receiptStart < 0 ? length : Math.min(receiptStart, length),
                receiptEnd < 0 ? length : Math.min(receiptEnd, length));
        FogHubCatalog.enableTvKeyboard(email);
        email.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (TextUtils.equals(emailDraft, s)) return;
                emailDraft = s.toString();
                receiptServerError = null;
                if (grid.selectedPlan() != null) clearFeedback();
                updateReceipt();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        Button pay = findViewById(R.id.foghub_wallet_pay);
        pay.setOnClickListener(v -> {
            JSONObject plan = grid.selectedPlan();
            if (plan != null) createPayment(plan);
        });
        grid.bind(plans, planId, plan -> {
            planId = plan.optInt("id");
            ((TextView) findViewById(R.id.foghub_wallet_credit_amount)).setText(rubles(FogHubBalance.creditedRubles(plan)));
            ((TextView) findViewById(R.id.foghub_wallet_due_amount)).setText(rubles(plan.optLong("price")));
            FogHubDisplay.setOptional(findViewById(R.id.foghub_wallet_plan_details), FogHubBalance.planDetails(plan));
            clearFeedback();
            updateReceipt();
        });
        if (grid.selectedPlan() == null) {
            planId = View.NO_ID;
            formFocus = 0;
            feedback(null, getString(R.string.foghub_plan_changed), 0, null);
            updateReceipt();
            if (grid.isInTouchMode()) {
                View first = grid.getChildAt(0);
                first.post(() -> first.requestRectangleOnScreen(new Rect(0, 0, first.getWidth(), first.getHeight()), true));
            }
        }
        if (formFocus == FOCUS_RECEIPT) email.requestFocus();
        else if (!grid.isInTouchMode()) {
            if (formFocus == FOCUS_PAY && pay.isEnabled()) pay.requestFocus();
            else grid.focusPlan(formFocus);
        }
    }

    private boolean updateReceipt() {
        EditText email = findViewById(R.id.foghub_receipt_input);
        TextView hint = findViewById(R.id.foghub_wallet_email_error);
        String address = email.getText().toString().trim();
        String problem = receiptServerError;
        if (problem == null && !address.isEmpty() && !Patterns.EMAIL_ADDRESS.matcher(address).matches()) {
            problem = getString(address.endsWith("@") ? R.string.foghub_wallet_email_domain : R.string.foghub_wallet_email_invalid);
        }
        boolean invalid = problem != null;
        if (invalid != email.isActivated()) {
            email.setActivated(invalid);
            email.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_foghub_wallet_email, 0,
                    invalid ? R.drawable.ic_foghub_wallet_email_error : 0, 0);
        }
        if (!TextUtils.equals(hint.getText(), invalid ? problem : "")) {
            FogHubDisplay.setOptional(hint, problem);
            if (invalid && email.hasFocus()) showReceiptHint(email, hint);
        }
        findViewById(R.id.foghub_wallet_pay).setEnabled(!invalid && planId > 0 && !creatingPayment);
        return !invalid;
    }

    private void showReceiptHint(EditText email, TextView hint) {
        email.post(() -> {
            if (email.hasFocus() && hint.isShown()) {
                email.requestRectangleOnScreen(new Rect(0, 0, email.getWidth(), hint.getBottom() - email.getTop()));
            }
        });
    }

    private void enablePaymentForm(boolean enabled) {
        findViewById(R.id.foghub_wallet_plan_grid).setEnabled(enabled);
        findViewById(R.id.foghub_receipt_input).setEnabled(enabled);
        updateReceipt();
    }

    private void createPayment(JSONObject plan) {
        if (busy() || creatingPayment || !updateReceipt()) return;
        rememberEmail();
        int price = plan.optInt("price");
        creatingPayment = true;
        InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(fields.getWindowToken(), 0);
        enablePaymentForm(false);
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
        }, this::paymentFailed);
    }

    private void paymentFailed(IOException error) {
        creatingPayment = false;
        if (error instanceof ApiException api && api.status == 404) {
            planId = View.NO_ID;
            loadPlans();
        } else if (error instanceof ApiException api && (api.status == 400 || api.status == 422)) {
            receiptServerError = api.fieldError("email");
            enablePaymentForm(true);
            String detail = errorText(error);
            if (receiptServerError == null || !detail.equals("email: " + receiptServerError)) {
                feedback(getString(R.string.foghub_wallet_pay_failed), detail, 0, null);
            }
            if (receiptServerError != null) {
                EditText email = findViewById(R.id.foghub_receipt_input);
                email.requestFocus();
                showReceiptHint(email, findViewById(R.id.foghub_wallet_email_error));
            }
        } else openBalance(R.string.foghub_payment_uncertain);
    }

    private void showCheckout() {
        walletPage(R.string.foghub_top_up_title);
        FogHubDisplay.row(fields, R.string.foghub_amount_due, rubles(invoiceAmount));
        if (amountChanged) note(getString(R.string.foghub_payment_amount_changed))
                .setTextColor(getResources().getColor(R.color.foghub_wallet_amber));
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
            feedback(null, getString(R.string.foghub_payment_no_browser), 0, null);
        }
    }

    private void openBalance(int feedback) {
        screen = Screen.BALANCE;
        checkoutUrl = null;
        checkingInvoice = false;
        notice = feedback;
        number = 1;
        type = 0;
        date = null;
        operationPageCount = null;
        loadBalance();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PAYMENT_BROWSER && browsing) {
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
        out.putString("receiptServerError", receiptServerError);
        out.putInt("formFocus", formFocus);
        out.putInt("receiptStart", receiptStart);
        out.putInt("receiptEnd", receiptEnd);
        out.putInt("balanceNotice", notice);
        out.putBoolean("creatingPayment", creatingPayment);
        out.putBoolean("browsing", browsing);
        out.putInt("invoiceAmount", invoiceAmount);
        out.putBoolean("amountChanged", amountChanged);
    }
}
