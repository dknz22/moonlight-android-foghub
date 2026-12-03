package com.limelight.foghub;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.window.OnBackInvokedDispatcher;

import com.limelight.utils.UiHelper;

import java.util.LinkedHashSet;

/** Hosts an explicit sign-in request and returns its result to the original caller. */
public final class FogHubActivity extends FogHubInputActivity implements FogHubAccountFragment.Host {
    static final String FOR_SIGN_IN = "foghub.signIn", SELECTED_TAB = "foghub.tab";
    static final String CHANGED_PC = "foghub.changedPc", CHANGED_PCS = "foghub.changedPcs";
    private FogHubAccountFragment account;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!getIntent().getBooleanExtra(FOR_SIGN_IN, false)) {
            startActivity(new Intent(this, FogHubCatalogActivity.class)
                    .putExtra(SELECTED_TAB, FogHubTabs.PROFILE).addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT));
            finish();
            return;
        }
        UiHelper.setLocale(this);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::navigateBack);
        }
        account = (FogHubAccountFragment) getFragmentManager().findFragmentById(android.R.id.content);
        if (account == null) {
            account = new FogHubAccountFragment();
            getFragmentManager().beginTransaction().add(android.R.id.content, account).commit();
        }
        account.setTabVisible(true);
    }

    @Override public void accountPageChanged(int title, boolean root) {
        setTitle(title);
    }

    @Override public boolean onPrepareOptionsMenu(Menu menu) {
        if (account != null) account.addRefreshMenu(menu);
        return super.onPrepareOptionsMenu(menu);
    }

    private void navigateBack() {
        if (account == null || !account.handleBack()) finish();
    }

    @Override public void onBackPressed() {
        navigateBack();
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            navigateBack();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    static void collectChangedPcs(LinkedHashSet<Integer> changed, int[] ids) {
        if (ids != null) for (int id : ids) if (id > 0) changed.add(id);
    }

    static int[] pcIds(LinkedHashSet<Integer> changed) {
        return changed.stream().mapToInt(Integer::intValue).toArray();
    }

    static Intent withChangedPcs(Intent result, LinkedHashSet<Integer> changed) {
        if (!changed.isEmpty()) {
            int[] ids = pcIds(changed);
            result.putExtra(CHANGED_PC, ids[ids.length - 1]).putExtra(CHANGED_PCS, ids);
        }
        return result;
    }
}
