package com.limelight.foghub;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import com.limelight.BuildConfig;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

final class FogHubUpdateClient {
    private static final String REPO = BuildConfig.RELEASE_REPOSITORY;
    private static final String RELEASES = "https://github.com/" + REPO + "/releases/";
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followSslRedirects(false).readTimeout(20, TimeUnit.SECONDS).build();
    private volatile Call pending;
    private volatile boolean closed;

    void close() {
        closed = true;
        Call call = pending;
        if (call != null) call.cancel();
    }

    private Response get(String url, int seconds) throws IOException {
        Call call = HTTP.newCall(new Request.Builder().url(url).build());
        pending = call;
        if (closed) throw new IOException("Closed");
        call.timeout().timeout(seconds, TimeUnit.SECONDS);
        Response response = call.execute();
        if (!response.isSuccessful()) {
            response.close();
            throw new IOException("HTTP " + response.code());
        }
        return response;
    }

    private String read(String url, int limit) throws IOException {
        try (Response response = get(url, 20)) {
            InputStream in = response.body().byteStream();
            ByteArrayOutputStream data = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) != -1;) {
                if (data.size() + n > limit) throw new IOException("Response too large");
                data.write(buffer, 0, n);
            }
            return data.toString("UTF-8");
        }
    }

    String check(boolean beta) throws IOException, JSONException {
        String tag = beta ? FogHubRelease.newestTag(read("https://api.github.com/repos/" +
                REPO + "/releases?per_page=30", 2097152)) : null;
        String path = tag == null ? "latest/download" : "download/" + tag;
        String json = read(RELEASES + path + "/update.json", 65536);
        FogHubRelease release = new FogHubRelease(json);
        if ((!beta && release.beta) || (tag != null && !tag.equals(release.tag))) {
            throw new JSONException("Wrong channel or tag");
        }
        return json;
    }

    void stage(Context context, FogHubRelease release, IntConsumer progress) throws Exception {
        File apk = new File(context.getCacheDir(), FogHubUpdateProvider.NAME);
        if (apk.length() == release.bytes) {
            try (FileInputStream in = new FileInputStream(apk)) {
                release.verify(in, null, ignored -> {});
                inspect(context, apk, release);
                return;
            } catch (IOException invalid) {
                apk.delete();
            }
        }
        File tmp = File.createTempFile("update-", ".apk", context.getCacheDir());
        try {
            try (Response response = get(RELEASES + "download/" + release.tag + "/" +
                    FogHubUpdateProvider.NAME, 900);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                release.verify(response.body().byteStream(), out, progress);
            }
            inspect(context, tmp, release);
            if (closed || !tmp.renameTo(apk)) throw new IOException("Cannot stage APK");
        } finally {
            tmp.delete();
        }
    }

    @SuppressWarnings("deprecation")
    private static void inspect(Context context, File apk, FogHubRelease release) throws Exception {
        PackageManager pm = context.getPackageManager();
        boolean modern = Build.VERSION.SDK_INT >= 29;
        int flags = modern ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo installed = pm.getPackageInfo(context.getPackageName(), flags);
        PackageInfo next = pm.getPackageArchiveInfo(apk.getPath(), flags);
        if (next == null || !installed.packageName.equals(next.packageName) ||
                !release.version.equals(next.versionName) ||
                (Build.VERSION.SDK_INT >= 28 ? next.getLongVersionCode() : next.versionCode) != release.code ||
                release.code <= BuildConfig.VERSION_CODE ||
                (Build.VERSION.SDK_INT >= 24 && next.applicationInfo.minSdkVersion > Build.VERSION.SDK_INT)) {
            throw new IOException("Unexpected package");
        }
        Signature[] current = modern ? installed.signingInfo.getApkContentsSigners() : installed.signatures;
        Signature[] incoming = modern ? next.signingInfo.getApkContentsSigners() : next.signatures;
        if (current == null || current.length == 0 || !Arrays.equals(current, incoming)) {
            throw new IOException("Unexpected signer");
        }
    }
}
