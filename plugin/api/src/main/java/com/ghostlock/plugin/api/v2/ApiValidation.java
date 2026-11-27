package com.ghostlock.plugin.api.v2;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

final class ApiValidation {
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern STABLE_CODE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:/-]*");
    // Canonical manifest identifier grammar: plugin-package-v2.schema.json#/$defs/id.
    private static final Pattern MANIFEST_ID = Pattern.compile("[A-Za-z][A-Za-z0-9_.-]{0,127}");
    private static final Pattern JVM_CLASS_NAME = Pattern.compile(
            "[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)+");

    private ApiValidation() {}

    static <T> T nonNull(T value, String name) {
        return Objects.requireNonNull(value, name);
    }

    static String text(String value, String name) {
        string(value, name);
        if (value.isEmpty()) {
            throw new IllegalArgumentException(name + " must not be empty");
        }
        return value;
    }

    static String string(String value, String name) {
        nonNull(value, name);
        if (!Normalizer.isNormalized(value, Normalizer.Form.NFC)) {
            throw new IllegalArgumentException(name + " must be NFC");
        }
        validateUnicode(value, name);
        return value;
    }

    static String stableCode(String value, String name) {
        text(value, name);
        if (!STABLE_CODE.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " is not a stable code");
        }
        return value;
    }

    static String manifestId(String value, String name) {
        text(value, name);
        if (!MANIFEST_ID.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " is not a canonical manifest identifier");
        }
        return value;
    }

    static String jvmClassName(String value, String name) {
        text(value, name);
        if (!JVM_CLASS_NAME.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must be a qualified JVM class name");
        }
        return value;
    }

    static String normalizedRelativePath(String value, String name) {
        text(value, name);
        if (value.startsWith("/") || value.endsWith("/") || value.indexOf('\\') >= 0) {
            throw new IllegalArgumentException(name + " must be a normalized relative path");
        }
        for (String segment : value.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException(name + " must be a normalized relative path");
            }
            for (int offset = 0; offset < segment.length(); ) {
                int codePoint = segment.codePointAt(offset);
                if (Character.isISOControl(codePoint)) {
                    throw new IllegalArgumentException(name + " contains a control character");
                }
                offset += Character.charCount(codePoint);
            }
        }
        return value;
    }

    static String technicalDetail(String value) {
        nonNull(value, "technicalDetail");
        validateUnicode(value, "technicalDetail");
        for (int offset = 0; offset < value.length(); ) {
            int codePoint = value.codePointAt(offset);
            int type = Character.getType(codePoint);
            if (Character.isISOControl(codePoint)
                    || type == Character.LINE_SEPARATOR
                    || type == Character.PARAGRAPH_SEPARATOR) {
                throw new IllegalArgumentException("technicalDetail must be single-line printable text");
            }
            offset += Character.charCount(codePoint);
        }
        if (value.getBytes(StandardCharsets.UTF_8).length > 4096) {
            throw new IllegalArgumentException("technicalDetail exceeds 4096 UTF-8 bytes");
        }
        return value;
    }

    static String sha256(String value) {
        nonNull(value, "value");
        if (!SHA256.matcher(value).matches()) {
            throw new IllegalArgumentException("SHA-256 must be 64 lowercase hexadecimal characters");
        }
        return value;
    }

    static <T> List<T> list(List<T> value, String name) {
        nonNull(value, name);
        if (value.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException(name + " contains null");
        }
        return List.copyOf(value);
    }

    static <T> Set<T> set(Set<T> value, String name) {
        nonNull(value, name);
        if (value.stream().anyMatch(Objects::isNull)) {
            throw new NullPointerException(name + " contains null");
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(value));
    }

    static <K, V> Map<K, V> map(Map<K, V> value, String name) {
        nonNull(value, name);
        if (value.entrySet().stream().anyMatch(e -> e.getKey() == null || e.getValue() == null)) {
            throw new NullPointerException(name + " contains null");
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(value));
    }

    static <T> Optional<T> optional(Optional<T> value, String name) {
        return nonNull(value, name);
    }

    static void unique(Collection<String> values, String name) {
        if (new LinkedHashSet<>(values).size() != values.size()) {
            throw new IllegalArgumentException(name + " contains duplicate values");
        }
    }

    private static void validateUnicode(String value, String name) {
        for (int offset = 0; offset < value.length(); ) {
            char unit = value.charAt(offset);
            if (Character.isSurrogate(unit)
                    && (!Character.isHighSurrogate(unit)
                    || offset + 1 >= value.length()
                    || !Character.isLowSurrogate(value.charAt(offset + 1)))) {
                throw new IllegalArgumentException(name + " contains an unpaired surrogate");
            }
            offset += Character.charCount(value.codePointAt(offset));
        }
    }
}
