package com.ghostlock.plugin.api.v2;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

public abstract class PluginValue {
    private static final Pattern DECIMAL = Pattern.compile(
            "-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");
    private static final PluginValue NULL = new Value(Tag.NULL, null);

    public enum Tag {
        NULL,
        BOOLEAN,
        SIGNED,
        UNSIGNED,
        DECIMAL,
        STRING,
        BYTES,
        LIST,
        OBJECT,
        DOCUMENT_REF,
        ARTIFACT_REF
    }

    private PluginValue() {}

    public abstract Tag tag();

    public static PluginValue nullValue() {
        return NULL;
    }

    public static PluginValue ofBoolean(boolean value) {
        return new Value(Tag.BOOLEAN, value);
    }

    public static PluginValue ofSigned(long value) {
        return new Value(Tag.SIGNED, value);
    }

    public static PluginValue ofUnsigned(long unsignedBits) {
        return new Value(Tag.UNSIGNED, unsignedBits);
    }

    public static PluginValue ofDecimal(String canonicalDecimal) {
        ApiValidation.nonNull(canonicalDecimal, "canonicalDecimal");
        if (!DECIMAL.matcher(canonicalDecimal).matches()) {
            throw new IllegalArgumentException("invalid decimal grammar");
        }
        BigDecimal parsed = new BigDecimal(canonicalDecimal);
        String normalized = parsed.signum() == 0
                ? "0"
                : parsed.stripTrailingZeros().toPlainString();
        return new Value(Tag.DECIMAL, normalized);
    }

    public static PluginValue ofString(String value) {
        ApiValidation.string(value, "value");
        return new Value(Tag.STRING, value);
    }

    public static PluginValue ofBytes(byte[] value) {
        return new Value(Tag.BYTES, ApiValidation.nonNull(value, "value").clone());
    }

    public static PluginValue ofList(List<PluginValue> value) {
        return new Value(Tag.LIST, ApiValidation.list(value, "value"));
    }

    public static PluginValue ofObject(Map<String, PluginValue> value) {
        ApiValidation.nonNull(value, "value");
        List<Map.Entry<String, PluginValue>> entries = new ArrayList<>(value.entrySet());
        entries.forEach(entry -> {
            ApiValidation.text(entry.getKey(), "object key");
            ApiValidation.nonNull(entry.getValue(), "object value");
        });
        entries.sort(Map.Entry.comparingByKey(PluginValue::compareUtf8));
        LinkedHashMap<String, PluginValue> ordered = new LinkedHashMap<>();
        entries.forEach(entry -> ordered.put(entry.getKey(), entry.getValue()));
        return new Value(Tag.OBJECT, Collections.unmodifiableMap(ordered));
    }

    public static PluginValue ofDocument(PluginDocumentHandle value) {
        return new Value(Tag.DOCUMENT_REF, ApiValidation.nonNull(value, "value"));
    }

    public static PluginValue ofArtifact(PluginArtifactHandle value) {
        return new Value(Tag.ARTIFACT_REF, ApiValidation.nonNull(value, "value"));
    }

    public boolean booleanValue() {
        return (Boolean) require(Tag.BOOLEAN);
    }

    public long signedValue() {
        return (Long) require(Tag.SIGNED);
    }

    public long unsignedBits() {
        return (Long) require(Tag.UNSIGNED);
    }

    public String decimalValue() {
        return (String) require(Tag.DECIMAL);
    }

    public String stringValue() {
        return (String) require(Tag.STRING);
    }

    public byte[] bytesValue() {
        return ((byte[]) require(Tag.BYTES)).clone();
    }

    int byteValueLength() {
        return ((byte[]) require(Tag.BYTES)).length;
    }

    @SuppressWarnings("unchecked")
    public List<PluginValue> listValue() {
        return (List<PluginValue>) require(Tag.LIST);
    }

    @SuppressWarnings("unchecked")
    public Map<String, PluginValue> objectValue() {
        return (Map<String, PluginValue>) require(Tag.OBJECT);
    }

    public PluginDocumentHandle documentValue() {
        return (PluginDocumentHandle) require(Tag.DOCUMENT_REF);
    }

    public PluginArtifactHandle artifactValue() {
        return (PluginArtifactHandle) require(Tag.ARTIFACT_REF);
    }

    private Object require(Tag expected) {
        if (tag() != expected) {
            throw new IllegalStateException("expected " + expected + " but was " + tag());
        }
        return ((Value) this).value;
    }

    private static int compareUtf8(String left, String right) {
        byte[] leftBytes = left.getBytes(StandardCharsets.UTF_8);
        byte[] rightBytes = right.getBytes(StandardCharsets.UTF_8);
        int common = Math.min(leftBytes.length, rightBytes.length);
        for (int index = 0; index < common; index++) {
            int comparison = Integer.compare(Byte.toUnsignedInt(leftBytes[index]), Byte.toUnsignedInt(rightBytes[index]));
            if (comparison != 0) return comparison;
        }
        return Integer.compare(leftBytes.length, rightBytes.length);
    }

    private static final class Value extends PluginValue {
        private final Tag tag;
        private final Object value;

        private Value(Tag tag, Object value) {
            this.tag = tag;
            this.value = value;
        }

        @Override
        public Tag tag() {
            return tag;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Value that) || tag != that.tag) return false;
            return tag == Tag.BYTES
                    ? Arrays.equals((byte[]) value, (byte[]) that.value)
                    : Objects.equals(value, that.value);
        }

        @Override
        public int hashCode() {
            return tag == Tag.BYTES ? Arrays.hashCode((byte[]) value) : Objects.hash(tag, value);
        }
    }
}
