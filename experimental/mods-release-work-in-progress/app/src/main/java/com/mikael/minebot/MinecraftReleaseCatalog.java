package com.mikael.minebot;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Official Minecraft Java release IDs, sourced from Mojang's version manifest v2. */
final class MinecraftReleaseCatalog {
    static final String MANIFEST_URL =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String PREFS = "minecraft_release_catalog";
    private static final String KEY_RELEASE_IDS = "java_release_ids";
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int READ_TIMEOUT_MS = 8_000;
    private static final int MAX_MANIFEST_BYTES = 4 * 1024 * 1024;
    private static final Pattern VERSION_ID = Pattern.compile("[0-9][A-Za-z0-9._-]{0,63}");

    private final SharedPreferences preferences;

    MinecraftReleaseCatalog(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Returns only previously cached, validated release IDs. Empty means no usable offline cache. */
    List<String> readCached() {
        try {
            String json = preferences.getString(KEY_RELEASE_IDS, null);
            if (json == null) return Collections.emptyList();
            JSONArray array = new JSONArray(json);
            Set<String> unique = new LinkedHashSet<>();
            for (int i = 0; i < array.length(); i++) {
                Object value = array.opt(i);
                if (value instanceof String && VERSION_ID.matcher((String) value).matches()) {
                    unique.add((String) value);
                }
            }
            return new ArrayList<>(unique);
        } catch (RuntimeException | JSONException ignored) {
            return Collections.emptyList();
        }
    }

    /** Fetches the official manifest, persists the release-only result, and returns its ordered IDs. */
    List<String> refresh() throws IOException, JSONException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(MANIFEST_URL).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/json");
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("Manifesto oficial respondeu HTTP " + status + ".");
            }
            int declaredLength = connection.getContentLength();
            if (declaredLength > MAX_MANIFEST_BYTES) throw new IOException("Manifesto oficial excede o limite aceito.");
            String json = readBounded(connection.getInputStream());
            List<String> versions = parseReleaseIds(json);
            if (versions.isEmpty()) throw new IOException("Manifesto não contém releases Java válidas.");
            // Cache failure must not invalidate a successfully fetched catalog.
            try { preferences.edit().putString(KEY_RELEASE_IDS, toJson(versions)).commit(); }
            catch (RuntimeException ignored) { }
            return versions;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** Package-visible for deterministic regression tests. Non-release entries are always excluded. */
    static List<String> parseReleaseIds(String manifest) throws JSONException, IOException {
        JSONObject root = new JSONObject(manifest);
        JSONArray entries = root.getJSONArray("versions");
        Set<String> unique = new LinkedHashSet<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            if (entry == null || !"release".equals(entry.optString("type", ""))) continue;
            String id = entry.optString("id", "");
            if (VERSION_ID.matcher(id).matches()) unique.add(id);
        }
        if (unique.isEmpty()) throw new IOException("Manifesto não contém releases Java válidas.");
        return new ArrayList<>(unique);
    }

    private static String readBounded(InputStream input) throws IOException {
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = stream.read(buffer)) != -1) {
                total += count;
                if (total > MAX_MANIFEST_BYTES) throw new IOException("Manifesto oficial excede o limite aceito.");
                output.write(buffer, 0, count);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String toJson(List<String> versions) {
        JSONArray array = new JSONArray();
        for (String version : versions) array.put(version);
        return array.toString();
    }
}
