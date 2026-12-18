package com.limelight.foghub;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.limelight.BuildConfig;
import com.limelight.R;

import org.json.JSONException;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Scoped to Home or About. Never launches UI over another activity. */
final class FogHubUpdates {
    private static final long INTERVAL = TimeUnit.HOURS.toMillis(6);
    private final Activity host;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final FogHubUpdateClient client = new FogHubUpdateClient();
    private SharedPreferences prefs;
    private Button check;
    private CheckBox beta;
    private boolean active, checking, closed, waitingPermission, downloading;
    private AlertDialog dialog;
    private FogHubRelease offer;

    FogHubUpdates(Activity host) {
        this.host = host;
    }

    private SharedPreferences preferences() {
        return host.getSharedPreferences("foghub-updates-" + BuildConfig.RELEASE_REPOSITORY.replace('/', '_'),
                Activity.MODE_PRIVATE);
    }

    void bind() {
        check = host.findViewById(R.id.update_check);
        beta = host.findViewById(R.id.update_beta);
        if (BuildConfig.ROOT_BUILD) {
            check.setVisibility(View.GONE);
            beta.setVisibility(View.GONE);
            return;
        }
        prefs = preferences();
        beta.setChecked(prefs.getBoolean("beta", false));
        beta.setOnCheckedChangeListener((button, enabled) -> prefs.edit()
                .putBoolean("beta", enabled).remove("last").remove("required").apply());
        check.setOnClickListener(v -> check(true));
        if (!check.isInTouchMode()) check.requestFocus();
    }

    void resume(boolean home) {
        if (BuildConfig.ROOT_BUILD) return;
        active = true;
        prefs = preferences();
        // Some Android builds restart the requesting activity when permission changes.
        String pending = prefs.getString("install", null);
        if (pending != null && prefs.getBoolean("home", false) == home) {
            prefs.edit().remove("install").apply();
            if (dialog == null && System.currentTimeMillis() < prefs.getLong("expires", 0)) {
                try {
                    FogHubRelease release = new FogHubRelease(pending);
                    if (release.code > BuildConfig.VERSION_CODE) {
                        show(release);
                        waitingPermission = true;
                    }
                } catch (JSONException ignored) {
                    // Invalid saved state. Continue with the normal check.
                }
            }
        }
        if (waitingPermission) {
            waitingPermission = false;
            if (canInstall()) download();
            return;
        }
        if (!home || dialog != null || checking) return;
        long age = System.currentTimeMillis() - prefs.getLong("last", 0);
        if (age < 0 || age >= INTERVAL) check(false);
        else cachedRequired();
    }

    void pause() { active = false; }

    void close() {
        closed = true;
        active = false;
        client.close();
        worker.shutdownNow();
        if (dialog != null) dialog.dismiss();
    }

    private void cachedRequired() {
        String json = prefs.getString("required", null);
        if (json == null) return;
        try {
            FogHubRelease required = new FogHubRelease(json);
            if (required.code > BuildConfig.VERSION_CODE) show(required);
            else prefs.edit().remove("required").apply();
        } catch (JSONException invalid) {
            prefs.edit().remove("required").apply();
        }
    }

    private void check(boolean manual) {
        if (checking) return;
        checking = true;
        boolean includeBeta = prefs.getBoolean("beta", false);
        if (manual) {
            check.setText(R.string.update_checking);
            beta.setEnabled(false);
        }
        worker.execute(() -> {
            try {
                String json = client.check(includeBeta);
                FogHubRelease release = new FogHubRelease(json);
                host.runOnUiThread(() -> {
                    if (!finishCheck()) return;
                    boolean newer = release.code > BuildConfig.VERSION_CODE;
                    prefs.edit().putLong("last", System.currentTimeMillis())
                            .putString("required", newer && release.mandatory ? json : null).apply();
                    if (newer) show(release);
                    else if (manual) toast(R.string.update_current);
                });
            } catch (Exception unavailable) {
                host.runOnUiThread(() -> {
                    if (!finishCheck()) return;
                    if (manual) toast(R.string.update_error);
                    else cachedRequired();
                });
            }
        });
    }

    private boolean finishCheck() {
        checking = false;
        if (closed || host.isFinishing()) return false;
        if (check != null) {
            check.setText(R.string.update_check);
            beta.setEnabled(true);
        }
        // A fast response can arrive before the first window focus event.
        // Home.pause() also fires when switching to another tab.
        return active;
    }

    private void toast(int id) {
        Toast.makeText(host, id, Toast.LENGTH_LONG).show();
    }

    private void show(FogHubRelease release) {
        offer = release;
        View content = host.getLayoutInflater().inflate(R.layout.foghub_update, null);
        TextView title = content.findViewById(R.id.update_title);
        title.setText(release.mandatory ? R.string.update_required : R.string.update_available);
        TextView notes = content.findViewById(R.id.update_notes);
        notes.setText(host.getString(R.string.update_versions, BuildConfig.VERSION_NAME, release.version)
                + "\n\n" + release.notes);
        Button action = content.findViewById(R.id.update_action);
        action.setText(host.getString(R.string.update_download, Formatter.formatFileSize(host, release.bytes)));
        action.setOnClickListener(v -> download());
        Button cancel = content.findViewById(R.id.update_cancel);
        cancel.setText(release.mandatory ? R.string.update_exit : R.string.update_later);
        cancel.setOnClickListener(v -> {
            if (release.mandatory) host.finishAffinity();
            else dialog.dismiss();
        });
        dialog = new AlertDialog.Builder(host, R.style.FogHubCatalogDialog)
                .setView(content).setCancelable(!release.mandatory).create();
        dialog.setOnDismissListener(d -> {
            dialog = null;
            waitingPermission = false;
        });
        dialog.show();
        action.requestFocus();
    }

    private void download() {
        if (downloading || dialog == null) return;
        downloading = true;
        AlertDialog owner = dialog;
        Button action = owner.findViewById(R.id.update_action);
        ProgressBar progress = owner.findViewById(R.id.update_progress);
        TextView status = owner.findViewById(R.id.update_status);
        progress.setVisibility(View.VISIBLE);
        progress.setProgress(0);
        status.setVisibility(View.GONE);
        action.setText(host.getString(R.string.update_progress, 0));
        FogHubRelease target = offer;
        worker.execute(() -> {
            try {
                client.stage(host.getApplicationContext(), target, percent -> host.runOnUiThread(() -> {
                    if (closed || dialog != owner) return;
                    action.setText(host.getString(R.string.update_progress, percent));
                    progress.setProgress(percent);
                }));
                host.runOnUiThread(() -> {
                    downloading = false;
                    if (closed || dialog != owner) return;
                    progress.setVisibility(View.GONE);
                    action.setText(R.string.update_install);
                    if (active && !host.isFinishing()) install(status);
                });
            } catch (Exception invalid) {
                if (BuildConfig.DEBUG) android.util.Log.w("FogHubUpdates", "APK verification failed", invalid);
                host.runOnUiThread(() -> {
                    downloading = false;
                    if (closed || dialog != owner) return;
                    progress.setVisibility(View.GONE);
                    status.setVisibility(View.VISIBLE);
                    status.setText(R.string.update_failed);
                    action.setText(R.string.update_download_retry);
                });
            }
        });
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || host.getPackageManager().canRequestPackageInstalls();
    }

    private void install(TextView status) {
        try {
            if (!canInstall()) {
                status.setVisibility(View.VISIBLE);
                status.setText(R.string.update_permission);
                waitingPermission = true;
                prefs.edit().putString("install", offer.json).putBoolean("home", check == null)
                        .putLong("expires", System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(5)).apply();
                host.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + host.getPackageName())));
                return;
            }
            Uri uri = Uri.parse("content://" + host.getPackageName() + ".updates/" + FogHubUpdateProvider.NAME);
            host.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, FogHubUpdateProvider.MIME)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (RuntimeException unavailable) {
            prefs.edit().remove("install").apply();
            waitingPermission = false;
            status.setVisibility(View.VISIBLE);
            status.setText(R.string.update_installer);
        }
    }
}
