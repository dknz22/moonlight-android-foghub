package com.limelight.foghub;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import com.limelight.R;
import com.limelight.utils.HelpLauncher;
import com.limelight.utils.UiHelper;

public class FogHubAboutActivity extends Activity {
    private final FogHubUpdates updates = new FogHubUpdates(this);

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        UiHelper.setLocale(this);
    }

    @Override protected void onResume() {
        super.onResume();
        updates.resume(false);
    }

    @Override protected void onPause() {
        updates.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        updates.close();
        super.onDestroy();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiHelper.setLocale(this);
        setTitle(R.string.foghub_about);
        setContentView(R.layout.foghub_about);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        FogHubDisplay.fitWidth(findViewById(R.id.foghub_scroll), findViewById(R.id.foghub_content));

        bindRepository(R.id.foghub_about_upstream, R.string.foghub_about_upstream,
                "moonlight-stream/moonlight-android");
        bindRepository(R.id.foghub_about_fork, R.string.foghub_about_fork,
                "dknz22/moonlight-android-foghub");

        View scroll = findViewById(R.id.foghub_scroll);
        scroll.setFocusable(false);
        updates.bind();

        TextView version = findViewById(R.id.foghub_about_version);
        try {
            String versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            version.setText(getString(R.string.foghub_about_version, versionName));
        } catch (PackageManager.NameNotFoundException e) {
            version.setVisibility(View.GONE);
        }
    }

    private void bindRepository(int rowId, int title, String repository) {
        View row = findViewById(rowId);
        ((TextView) row.findViewById(android.R.id.text1)).setText(title);
        ((TextView) row.findViewById(android.R.id.text2)).setText(repository);
        row.setOnClickListener(v -> HelpLauncher.launchUrl(this, "https://github.com/" + repository));
    }

    @Override
    public boolean onNavigateUp() {
        finish();
        return true;
    }
}
