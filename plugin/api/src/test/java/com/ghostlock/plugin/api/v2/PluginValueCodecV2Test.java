package com.ghostlock.plugin.api.v2;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.Test;

public final class PluginValueCodecV2Test {
    private static final PluginValueBudget BUDGET =
            new PluginValueBudget(32, 65_536, 1_048_576, 4_194_304, 8_388_608);

    @Test
    public void normativePrimitiveAndContainerVectorsMatchByteForByte() {
        assertHex("0000", PluginValue.nullValue());
        assertHex("010101", PluginValue.ofBoolean(true));
        assertHex("02080000000000000001", PluginValue.ofSigned(1));
        for (String input : List.of("1", "1.0", "10e-1", "1e+00")) {
            assertHex("040131", PluginValue.ofDecimal(input));
        }
        assertHex("0502c3a9", PluginValue.ofString("é"));
        assertHex("0706020000010101",
                PluginValue.ofList(List.of(PluginValue.nullValue(), PluginValue.ofBoolean(true))));
        assertHex("080d01016102080000000000000001",
                PluginValue.ofObject(Map.of("a", PluginValue.ofSigned(1))));
    }

    @Test
    public void fullDocumentHandleVectorBindsExactDescriptor() {
        ExactPackageRef producer = new ExactPackageRef(
                new PackageReleaseRef(new StablePackageRef("p", "q"), 1),
                new TargetVariant(PluginPlatform.ANDROID, PluginArchitecture.ARM64,
                        "a", "v", 1, false),
                new Sha256("11".repeat(32)));
        PluginDocumentDescriptor descriptor = new PluginDocumentDescriptor(
                "s", new ContractVersion(1, 0), "o", new Sha256("00".repeat(32)),
                new PluginProvenance(ProvenanceKind.BUILTIN, producer, Optional.empty()));
        PluginDocumentHandle handle = new PluginDocumentHandle() {
            @Override public PluginDocumentDescriptor descriptor() { return descriptor; }
            @Override public InputStream openStream() { return new ByteArrayInputStream(new byte[0]); }
        };
        assertHex("095501730100016f00000000000000000000000000000000000000000000000000000000000000000001700171010000016101760100111111111111111111111111111111111111111111111111111111111111111100",
                PluginValue.ofDocument(handle));

        byte[] encoded = PluginValueCodec.encode(PluginValue.ofDocument(handle), BUDGET);
        PluginValue decoded = PluginValueCodec.decode(encoded, BUDGET, new PluginValueCodec.HandleResolver() {
            @Override
            public PluginDocumentHandle document(PluginDocumentDescriptor requested) {
                assertEquals(descriptor, requested);
                return handle;
            }

            @Override
            public PluginArtifactHandle artifact(PluginArtifactDescriptor requested) {
                throw new AssertionError("unexpected artifact resolution");
            }
        });
        assertEquals(descriptor, decoded.documentValue().descriptor());
        assertArrayEquals(encoded, PluginValueCodec.encode(decoded, BUDGET));
    }

    @Test
    public void valuesAreDefensiveCanonicalAndBudgeted() {
        byte[] source = {1, 2};
        PluginValue bytes = PluginValue.ofBytes(source);
        source[0] = 9;
        assertArrayEquals(new byte[] {1, 2}, bytes.bytesValue());
        byte[] copy = bytes.bytesValue();
        copy[1] = 8;
        assertArrayEquals(new byte[] {1, 2}, bytes.bytesValue());

        assertEquals("0", PluginValue.ofDecimal("-0.000e9").decimalValue());
        assertEquals(List.of("a", "é"),
                PluginValue.ofObject(Map.of("é", PluginValue.nullValue(),
                        "a", PluginValue.nullValue())).objectValue().keySet().stream().toList());
        assertThrows(IllegalStateException.class, () -> PluginValue.ofSigned(1).stringValue());
        assertThrows(IllegalArgumentException.class, () -> PluginValue.ofDecimal("01"));
        assertThrows(IllegalArgumentException.class, () -> PluginValue.ofString("\ud800"));
        assertThrows(IllegalArgumentException.class,
                () -> PluginValueCodec.encode(
                        PluginValue.ofList(List.of(PluginValue.ofList(List.of(PluginValue.nullValue())))),
                        new PluginValueBudget(2, 10, 10, 10, 100)));

        PluginValue nested = PluginValue.ofObject(Map.of(
                "empty", PluginValue.ofString(""),
                "list", PluginValue.ofList(List.of(
                        PluginValue.ofUnsigned(-1), PluginValue.ofBytes(new byte[] {7, 8})))));
        byte[] encoded = PluginValueCodec.encode(nested, BUDGET);
        PluginValue decoded = PluginValueCodec.decode(encoded, BUDGET, rejectingResolver());
        assertEquals(nested, decoded);
        assertArrayEquals(encoded, PluginValueCodec.encode(decoded, BUDGET));

        assertThrows(IllegalArgumentException.class,
                () -> PluginValueCodec.decode(hex("008000"), BUDGET, rejectingResolver()));
        assertThrows(IllegalArgumentException.class,
                () -> PluginValueCodec.decode(hex("0705ffffffff07"), BUDGET, rejectingResolver()));
    }

    private static void assertHex(String expected, PluginValue value) {
        assertEquals(expected, java.util.HexFormat.of().formatHex(PluginValueCodec.encode(value, BUDGET)));
    }

    private static byte[] hex(String value) {
        return java.util.HexFormat.of().parseHex(value);
    }

    private static PluginValueCodec.HandleResolver rejectingResolver() {
        return new PluginValueCodec.HandleResolver() {
            @Override
            public PluginDocumentHandle document(PluginDocumentDescriptor descriptor) {
                throw new AssertionError("unexpected document resolution");
            }

            @Override
            public PluginArtifactHandle artifact(PluginArtifactDescriptor descriptor) {
                throw new AssertionError("unexpected artifact resolution");
            }
        };
    }
}
