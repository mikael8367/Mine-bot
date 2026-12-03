package com.mikael.minebot;

import android.net.Uri;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Immutable connection settings for one locally stored bot profile. */
public final class BotProfile {
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");
    private static final Pattern JAVA_NAME_PATTERN = Pattern.compile("\\A[A-Za-z0-9_]{1,16}\\z");

    public final String id;
    public final String name;
    public final String host;
    public final int port;
    public final String version;
    public final String edition;
    /** Whether the runtime should retry after a confirmed disconnect; defaults off. */
    public final boolean autoReconnect;
    /** SAF content URIs selected for this profile; these are references, not proof of mod support. */
    public final List<String> modJarUris;

    /** Backward-compatible constructor; profiles without an edition are Java profiles. */
    public BotProfile(String id, String name, String host, int port, String version) {
        this(id, name, host, port, version, "JAVA");
    }

    public BotProfile(String id, String name, String host, int port, String version, String edition) {
        this(id, name, host, port, version, edition, false);
    }

    public BotProfile(String id, String name, String host, int port, String version, String edition,
                      boolean autoReconnect) {
        this(id, name, host, port, version, edition, autoReconnect, Collections.<String>emptyList());
    }

    public BotProfile(String id, String name, String host, int port, String version, String edition,
                      boolean autoReconnect, List<String> modJarUris) {
        requireUuid(id);
        requireEdition(edition);
        requireName(name, edition);
        requireHost(host);
        requirePort(port);
        requireVersion(version);
        this.id = id;
        this.name = name;
        this.host = host;
        this.port = port;
        this.version = version;
        this.edition = edition;
        this.autoReconnect = autoReconnect;
        this.modJarUris = immutableContentUris(modJarUris);
    }

    private static List<String> immutableContentUris(List<String> values) {
        if (values == null) throw new IllegalArgumentException("Mod JAR URI list must not be null.");
        List<String> copy = new ArrayList<>();
        Set<String> unique = new HashSet<>();
        for (String value : values) {
            if (value == null) throw new IllegalArgumentException("Mod JAR URI must not be null.");
            Uri uri = Uri.parse(value);
            if (!"content".equals(uri.getScheme()) || uri.getAuthority() == null || value.length() > 8192) {
                throw new IllegalArgumentException("Mod JAR reference must be a content URI.");
            }
            if (unique.add(value)) copy.add(value);
        }
        return Collections.unmodifiableList(copy);
    }

    static void requireUuid(String value) {
        if (value == null || !UUID_PATTERN.matcher(value).matches()) {
            throw new IllegalArgumentException("Profile ID must be a UUID.");
        }
        try {
            UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Profile ID must be a UUID.", e);
        }
    }

    static void requireEdition(String value) {
        if (!"JAVA".equals(value) && !"BEDROCK".equals(value)) {
            throw new IllegalArgumentException("Edition must be JAVA or BEDROCK.");
        }
    }

    static void requireName(String value) {
        requireName(value, "JAVA");
    }

    static void requireName(String value, String edition) {
        requireEdition(edition);
        if ("JAVA".equals(edition)) {
            if (value == null || !JAVA_NAME_PATTERN.matcher(value).matches()) {
                throw new IllegalArgumentException("Java name must contain 1-16 letters, digits, or underscores.");
            }
            return;
        }
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("Bedrock name must contain 1-32 characters without edge spaces.");
        }
        int characterCount = value.codePointCount(0, value.length());
        int firstCharacter = value.codePointAt(0);
        int lastCharacter = value.codePointBefore(value.length());
        if (characterCount < 1 || characterCount > 32
                || Character.isWhitespace(firstCharacter) || Character.isSpaceChar(firstCharacter)
                || Character.isWhitespace(lastCharacter) || Character.isSpaceChar(lastCharacter)) {
            throw new IllegalArgumentException("Bedrock name must contain 1-32 characters without edge spaces.");
        }
        for (int offset = 0; offset < value.length();) {
            int character = value.codePointAt(offset);
            if (Character.isISOControl(character)) {
                throw new IllegalArgumentException("Bedrock name must not contain control characters.");
            }
            offset += Character.charCount(character);
        }
    }

    static void requireHost(String value) {
        if (value == null || value.length() > 253 || value.isEmpty()
                || !value.equals(value.trim()) || value.contains("://")) {
            throw new IllegalArgumentException("Host must be a non-empty address without a scheme or whitespace.");
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i)) || Character.isISOControl(value.charAt(i))) {
                throw new IllegalArgumentException("Host must not contain whitespace or control characters.");
            }
        }
    }

    static void requirePort(int value) {
        if (value < 1 || value > 65535) {
            throw new IllegalArgumentException("Port must be between 1 and 65535.");
        }
    }

    static void requireVersion(String value) {
        // Empty means unknown for profiles migrated from the previous host/port/name-only format.
        if (value == null || value.length() > 64) {
            throw new IllegalArgumentException("Version must be at most 64 characters.");
        }
        for (int i = 0; i < value.length(); i++) {
            if (Character.isWhitespace(value.charAt(i)) || Character.isISOControl(value.charAt(i))) {
                throw new IllegalArgumentException("Version must not contain whitespace or control characters.");
            }
        }
    }
}
