package com.limelight.foghub;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class FogHubRelease {
    private static final Pattern TAG = Pattern.compile("v([1-9][0-9]{0,8})-([A-Za-z0-9][A-Za-z0-9._-]{0,63})");
    final int code;
    final String version, notes, hash, tag, json;
    final boolean mandatory, beta;
    final long bytes;

    FogHubRelease(String json) throws JSONException {
        this.json = json;
        JSONObject data = new JSONObject(json);
        code = data.getInt("versionCode");
        version = data.getString("versionName");
        tag = "v" + code + "-" + version;
        hash = data.getString("sha256");
        bytes = data.getLong("size");
        notes = data.getString("notes");
        mandatory = data.getBoolean("mandatory");
        beta = data.getBoolean("beta");
        if (!TAG.matcher(tag).matches() || !hash.matches("[a-f0-9]{64}") ||
                bytes <= 0 || bytes > 512L * 1024 * 1024 || notes.length() > 4000 ||
                data.getInt("minSdk") != 21) throw new JSONException("Invalid release");
    }

    static String newestTag(String json) throws JSONException {
        JSONArray releases = new JSONArray(json);
        int highest = 0;
        String result = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject item = releases.getJSONObject(i);
            if (item.optBoolean("draft")) continue;
            String name = item.getString("tag_name");
            Matcher match = TAG.matcher(name);
            if (match.matches() && Integer.parseInt(match.group(1)) > highest) {
                highest = Integer.parseInt(match.group(1));
                result = name;
            }
        }
        return result;
    }

    void verify(InputStream in, OutputStream out, IntConsumer progress) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[65536];
        long count = 0;
        int previous = -1;
        for (int n; (n = in.read(buffer)) != -1;) {
            count += n;
            if (count > bytes) throw new IOException("Oversized APK");
            sha.update(buffer, 0, n);
            if (out != null) out.write(buffer, 0, n);
            int percent = (int) (count * 100 / bytes);
            if (percent != previous) progress.accept(percent);
            previous = percent;
        }
        StringBuilder actual = new StringBuilder();
        for (byte b : sha.digest()) actual.append(String.format(Locale.ROOT, "%02x", b));
        if (count != bytes || !hash.contentEquals(actual)) throw new IOException("Invalid APK");
    }
}
