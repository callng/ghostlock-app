package com.ghostlock.plugin.api.v2;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.Test;

public final class PluginValueWireTest {
    private static final PluginValueBudget BUDGET =
            new PluginValueBudget(32, 65_536, 1_048_576, 4_194_304, 8_388_608);

    @Test
    public void normativePrimitiveAndContainerVectorsMatchByteForByte() throws Exception {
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
    public void fullDocumentHandleVectorBindsExactDescriptor() throws Exception {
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

        byte[] encoded = PluginValueWire.encode(PluginValue.ofDocument(handle), BUDGET);
        PluginValue decoded = PluginValueWire.decode(encoded, BUDGET, new PluginValueHandleResolver() {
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
        assertArrayEquals(encoded, PluginValueWire.encode(decoded, BUDGET));
    }

    @Test
    public void valuesAreDefensiveCanonicalAndBudgeted() throws Exception {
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
        PluginException failure = assertThrows(PluginException.class,
                () -> PluginValueWire.encode(
                        PluginValue.ofList(List.of(PluginValue.ofList(List.of(PluginValue.nullValue())))),
                        new PluginValueBudget(2, 10, 10, 10, 100)));
        assertEquals(PluginFailureCode.RESOURCE_EXHAUSTED, failure.code());

        PluginValue nested = PluginValue.ofObject(Map.of(
                "empty", PluginValue.ofString(""),
                "list", PluginValue.ofList(List.of(
                        PluginValue.ofUnsigned(-1), PluginValue.ofBytes(new byte[] {7, 8})))));
        byte[] encoded = PluginValueWire.encode(nested, BUDGET);
        PluginValue decoded = PluginValueWire.decode(encoded, BUDGET, rejectingResolver());
        assertEquals(nested, decoded);
        assertArrayEquals(encoded, PluginValueWire.encode(decoded, BUDGET));

        failure = assertThrows(PluginException.class,
                () -> PluginValueWire.decode(hex("008000"), BUDGET, rejectingResolver()));
        assertEquals(PluginFailureCode.INVALID_INPUT, failure.code());
        failure = assertThrows(PluginException.class,
                () -> PluginValueWire.decode(hex("0705ffffffff07"), BUDGET, rejectingResolver()));
        assertEquals(PluginFailureCode.RESOURCE_EXHAUSTED, failure.code());
    }

    @Test
    public void handleResolverFailuresAreTypedAndFailClosed() throws Exception {
        PluginArtifactDescriptor descriptor = artifactDescriptor();
        PluginArtifactHandle handle = artifact(descriptor);
        byte[] encoded = PluginValueWire.encode(PluginValue.ofArtifact(handle), BUDGET);

        PluginException failure = assertThrows(PluginException.class,
                () -> PluginValueWire.decode(encoded, BUDGET, new PluginValueHandleResolver() {
                    @Override public PluginDocumentHandle document(PluginDocumentDescriptor value) {
                        throw new AssertionError("unexpected document resolution");
                    }
                    @Override public PluginArtifactHandle artifact(PluginArtifactDescriptor value) {
                        return null;
                    }
                }));
        assertEquals(PluginFailureCode.NOT_FOUND, failure.code());

        PluginArtifactHandle mismatched = artifact(new PluginArtifactDescriptor(
                descriptor.kindId(), descriptor.target(), "other-object",
                descriptor.contentSha256(), descriptor.provenance()));
        failure = assertThrows(PluginException.class,
                () -> PluginValueWire.decode(encoded, BUDGET, new PluginValueHandleResolver() {
                    @Override public PluginDocumentHandle document(PluginDocumentDescriptor value) {
                        throw new AssertionError("unexpected document resolution");
                    }
                    @Override public PluginArtifactHandle artifact(PluginArtifactDescriptor value) {
                        return mismatched;
                    }
                }));
        assertEquals(PluginFailureCode.IDENTITY_MISMATCH, failure.code());

        failure = assertThrows(PluginException.class,
                () -> PluginValueWire.decode(encoded, BUDGET, new PluginValueHandleResolver() {
                    @Override public PluginDocumentHandle document(PluginDocumentDescriptor value) {
                        throw new AssertionError("unexpected document resolution");
                    }
                    @Override public PluginArtifactHandle artifact(PluginArtifactDescriptor value) {
                        throw new IllegalStateException("resolver bug");
                    }
                }));
        assertEquals(PluginFailureCode.CONTRACT_FAILURE, failure.code());

        PluginArtifactHandle nullDescriptor = artifact(null);
        failure = assertThrows(PluginException.class,
                () -> PluginValueWire.decode(encoded, BUDGET, new PluginValueHandleResolver() {
                    @Override public PluginDocumentHandle document(PluginDocumentDescriptor value) {
                        throw new AssertionError("unexpected document resolution");
                    }
                    @Override public PluginArtifactHandle artifact(PluginArtifactDescriptor value) {
                        return nullDescriptor;
                    }
                }));
        assertEquals(PluginFailureCode.CONTRACT_FAILURE, failure.code());
    }

    @Test
    public void canonicalValidationNeverRereadsResolvedHandleDescriptor() throws Exception {
        PluginArtifactDescriptor descriptor = artifactDescriptor();
        PluginArtifactHandle source = artifact(descriptor);
        byte[] encoded = PluginValueWire.encode(PluginValue.ofArtifact(source), BUDGET);
        int[] descriptorReads = {0};
        PluginArtifactHandle stateful = new PluginArtifactHandle() {
            @Override
            public PluginArtifactDescriptor descriptor() {
                if (descriptorReads[0]++ == 0) return descriptor;
                throw new IllegalStateException("descriptor read twice");
            }
            @Override public InputStream openStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public MaterializedArtifactLease materializeReadOnly() { return null; }
        };
        PluginValue decoded = PluginValueWire.decode(
                encoded, BUDGET, new PluginValueHandleResolver() {
                    @Override public PluginDocumentHandle document(PluginDocumentDescriptor value) {
                        throw new AssertionError("unexpected document resolution");
                    }
                    @Override public PluginArtifactHandle artifact(PluginArtifactDescriptor value) {
                        return stateful;
                    }
                });
        assertSame(stateful, decoded.artifactValue());
        assertEquals(1, descriptorReads[0]);
    }

    @Test
    public void canonicalBudgetIsMeasuredBeforeSharedBytesAreExpanded() {
        PluginValue shared = PluginValue.ofBytes(new byte[256 * 1024]);
        PluginValue repeated = PluginValue.ofList(Collections.nCopies(1_000, shared));
        PluginValueBudget smallCanonicalBudget = new PluginValueBudget(
                4, 2_000, 1_024, 512 * 1024, 1_024 * 1024);
        PluginException failure = assertThrows(PluginException.class,
                () -> PluginValueWire.encode(repeated, smallCanonicalBudget));
        assertEquals(PluginFailureCode.RESOURCE_EXHAUSTED, failure.code());
    }

    private static void assertHex(String expected, PluginValue value) throws PluginException {
        assertEquals(expected, java.util.HexFormat.of().formatHex(PluginValueWire.encode(value, BUDGET)));
    }

    private static byte[] hex(String value) {
        return java.util.HexFormat.of().parseHex(value);
    }

    private static PluginValueHandleResolver rejectingResolver() {
        return new PluginValueHandleResolver() {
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

    private static PluginArtifactDescriptor artifactDescriptor() {
        TargetVariant target = new TargetVariant(
                PluginPlatform.ANDROID, PluginArchitecture.ARM64,
                "arm64-v8a", "release", 28, false);
        ExactPackageRef producer = new ExactPackageRef(
                new PackageReleaseRef(new StablePackageRef("publisher", "package"), 1),
                target, new Sha256("11".repeat(32)));
        return new PluginArtifactDescriptor(
                "web-bundle", target, "bundle", new Sha256("22".repeat(32)),
                new PluginProvenance(ProvenanceKind.IMPORTED, producer, Optional.empty()));
    }

    private static PluginArtifactHandle artifact(PluginArtifactDescriptor descriptor) {
        return new PluginArtifactHandle() {
            @Override public PluginArtifactDescriptor descriptor() { return descriptor; }
            @Override public InputStream openStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public MaterializedArtifactLease materializeReadOnly() { return null; }
        };
    }
}
