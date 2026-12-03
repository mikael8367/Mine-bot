package com.mikael.minebot;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Synchronous, non-destructive JSON persistence for bot profiles. */
public final class ProfileStore {
    private static final String PREFERENCES_NAME = "profile";
    private static final String PROFILES_KEY = "bot_profiles_json";
    private static final String LEGACY_HOST_KEY = "host";
    private static final String LEGACY_PORT_KEY = "port";
    private static final String LEGACY_NAME_KEY = "name";
    private static final Object LOCK = new Object();

    private final SharedPreferences preferences;

    public ProfileStore(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("Context must not be null.");
        }
        try {
            preferences = context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
            if (preferences == null) {
                throw new IllegalStateException("SharedPreferences is unavailable.");
            }
        } catch (RuntimeException e) {
            throw storageError("Could not open profile storage.", e);
        }
    }

    /** Loads a snapshot; migrates the previous single profile on first access. */
    public List<BotProfile> load() {
        synchronized (LOCK) {
            try {
                StoredProfiles stored = readStoredProfiles();
                if (stored.migrated) writeProfiles(stored.profiles);
                return new ArrayList<>(stored.profiles);
            } catch (IllegalStateException e) {
                throw e;
            } catch (RuntimeException e) {
                throw storageError("Could not load profiles.", e);
            }
        }
    }

    /** Adds or replaces the profile with the same UUID. */
    public boolean save(BotProfile profile) {
        if (profile == null) {
            throw new IllegalArgumentException("Profile must not be null.");
        }
        validateProfile(profile);
        synchronized (LOCK) {
            try {
                StoredProfiles stored = readStoredProfiles();
                List<BotProfile> updated = new ArrayList<>(stored.profiles);
                int existingIndex = indexOfId(updated, profile.id);
                if (existingIndex >= 0) updated.set(existingIndex, profile);
                else updated.add(profile);
                writeProfiles(updated);
                return true;
            } catch (IllegalStateException e) {
                throw e;
            } catch (RuntimeException e) {
                throw storageError("Could not save profile.", e);
            }
        }
    }

    /** Deletes a profile by UUID. Returns false if it did not exist. */
    public boolean delete(String id) {
        BotProfile.requireUuid(id);
        synchronized (LOCK) {
            try {
                StoredProfiles stored = readStoredProfiles();
                List<BotProfile> updated = new ArrayList<>(stored.profiles);
                int index = indexOfId(updated, id);
                if (index >= 0) updated.remove(index);
                if (index >= 0 || stored.migrated) writeProfiles(updated);
                return index >= 0;
            } catch (IllegalStateException e) {
                throw e;
            } catch (RuntimeException e) {
                throw storageError("Could not delete profile.", e);
            }
        }
    }

    private StoredProfiles readStoredProfiles() {
        if (preferences.contains(PROFILES_KEY)) {
            final String json;
            try {
                json = preferences.getString(PROFILES_KEY, null);
            } catch (RuntimeException e) {
                throw storageError("Stored profile data has an invalid type.", e);
            }
            if (json == null) {
                throw new IllegalStateException("Stored profile JSON is missing or corrupt; existing data was left untouched.");
            }
            return parseProfiles(json);
        }
        return readLegacyProfiles();
    }

    private StoredProfiles readLegacyProfiles() {
        boolean hasHost = preferences.contains(LEGACY_HOST_KEY);
        boolean hasPort = preferences.contains(LEGACY_PORT_KEY);
        boolean hasName = preferences.contains(LEGACY_NAME_KEY);
        if (!hasHost && !hasPort && !hasName) {
            return new StoredProfiles(new ArrayList<BotProfile>(), false);
        }

        try {
            String host = hasHost ? preferences.getString(LEGACY_HOST_KEY, null) : null;
            if (host == null || host.isEmpty()) {
                throw new IllegalStateException("Legacy profile is incomplete; existing data was left untouched.");
            }
            if (!hasPort || !hasName) {
                throw new IllegalStateException("Legacy profile is incomplete; existing data was left untouched.");
            }
            int port = preferences.getInt(LEGACY_PORT_KEY, -1);
            String name = preferences.getString(LEGACY_NAME_KEY, null);
            BotProfile migrated = new BotProfile(UUID.randomUUID().toString(), name, host, port, "");
            List<BotProfile> profiles = new ArrayList<>();
            profiles.add(migrated);
            return new StoredProfiles(profiles, true);
        } catch (IllegalStateException e) {
            throw e;
        } catch (RuntimeException e) {
            throw storageError("Legacy profile is invalid; existing data was left untouched.", e);
        }
    }

    private static StoredProfiles parseProfiles(String json) {
        try {
            JSONArray array = new JSONArray(json);
            List<BotProfile> profiles = new ArrayList<>(array.length());
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject object = array.getJSONObject(i);
                String id = requireJsonString(object, "id");
                String name = requireJsonString(object, "name");
                String host = requireJsonString(object, "host");
                int port = requireJsonPort(object, "port");
                String version = requireJsonString(object, "version");
                boolean hasEdition = object.has("edition");
                String edition = hasEdition ? requireJsonString(object, "edition") : "JAVA";
                boolean hasReconnect = object.has("autoReconnect");
                Object reconnectValue = hasReconnect ? object.get("autoReconnect") : Boolean.FALSE;
                if (!(reconnectValue instanceof Boolean)) throw new JSONException("Expected boolean field: autoReconnect");
                boolean hasModJars = object.has("modJarUris");
                List<String> modJarUris = new ArrayList<>();
                if (hasModJars) {
                    JSONArray jarArray = object.getJSONArray("modJarUris");
                    for (int jarIndex = 0; jarIndex < jarArray.length(); jarIndex++) {
                        Object uriValue = jarArray.get(jarIndex);
                        if (!(uriValue instanceof String)) throw new JSONException("Expected string in modJarUris.");
                        modJarUris.add((String) uriValue);
                    }
                }
                BotProfile profile;
                try {
                    profile = new BotProfile(id, name, host, port, version, edition,
                            (Boolean) reconnectValue, modJarUris);
                } catch (IllegalArgumentException e) {
                    throw storageError("Stored profile fields are invalid; existing data was left untouched.", e);
                }
                if (!ids.add(profile.id)) {
                    throw new IllegalStateException("Stored profiles contain a duplicate ID; existing data was left untouched.");
                }
                profiles.add(profile);
            }
            boolean migrated = false;
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.getJSONObject(i);
                if (!item.has("edition") || !item.has("autoReconnect") || !item.has("modJarUris")) {
                    migrated = true;
                    break;
                }
            }
            return new StoredProfiles(profiles, migrated);
        } catch (JSONException e) {
            throw storageError("Stored profile JSON is corrupt; existing data was left untouched.", e);
        }
    }

    private static String requireJsonString(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof String)) {
            throw new JSONException("Expected string field: " + key);
        }
        return (String) value;
    }

    private static int requireJsonPort(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof Number)) {
            throw new JSONException("Expected numeric field: " + key);
        }
        Number number = (Number) value;
        long longValue = number.longValue();
        double doubleValue = number.doubleValue();
        if (doubleValue != (double) longValue || longValue < Integer.MIN_VALUE || longValue > Integer.MAX_VALUE) {
            throw new JSONException("Invalid numeric field: " + key);
        }
        return (int) longValue;
    }

    private void writeProfiles(List<BotProfile> profiles) {
        final String json;
        try {
            JSONArray array = new JSONArray();
            for (BotProfile profile : profiles) {
                validateProfile(profile);
                JSONObject object = new JSONObject();
                object.put("id", profile.id);
                object.put("name", profile.name);
                object.put("host", profile.host);
                object.put("port", profile.port);
                object.put("version", profile.version);
                object.put("edition", profile.edition);
                object.put("autoReconnect", profile.autoReconnect);
                JSONArray modJars = new JSONArray();
                for (String uri : profile.modJarUris) modJars.put(uri);
                object.put("modJarUris", modJars);
                array.put(object);
            }
            json = array.toString();
        } catch (JSONException | IllegalArgumentException e) {
            throw storageError("Could not encode profiles; existing data was left untouched.", e);
        }

        try {
            if (!preferences.edit().putString(PROFILES_KEY, json).commit()) {
                throw new IllegalStateException("Could not synchronously commit profiles; existing data was left untouched.");
            }
        } catch (IllegalStateException e) {
            throw e;
        } catch (RuntimeException e) {
            throw storageError("Could not synchronously commit profiles; existing data was left untouched.", e);
        }
    }

    private static void validateProfile(BotProfile profile) {
        try {
            BotProfile.requireUuid(profile.id);
            BotProfile.requireEdition(profile.edition);
            BotProfile.requireName(profile.name, profile.edition);
            BotProfile.requireHost(profile.host);
            BotProfile.requirePort(profile.port);
            BotProfile.requireVersion(profile.version);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Profile is invalid.", e);
        }
    }

    private static int indexOfId(List<BotProfile> profiles, String id) {
        for (int i = 0; i < profiles.size(); i++) {
            if (profiles.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    private static IllegalStateException storageError(String message, Throwable cause) {
        return new IllegalStateException(message, cause);
    }

    private static final class StoredProfiles {
        final List<BotProfile> profiles;
        final boolean migrated;

        StoredProfiles(List<BotProfile> profiles, boolean migrated) {
            this.profiles = profiles;
            this.migrated = migrated;
        }
    }
}
