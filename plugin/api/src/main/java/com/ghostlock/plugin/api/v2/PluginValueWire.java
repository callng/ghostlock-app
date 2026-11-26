package com.ghostlock.plugin.api.v2;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class PluginValueWire {
    private static final PluginValueHandleResolver DESCRIPTOR_SNAPSHOT_RESOLVER =
            new PluginValueHandleResolver() {
                @Override
                public PluginDocumentHandle document(PluginDocumentDescriptor descriptor) {
                    return new DescriptorDocumentHandle(descriptor);
                }

                @Override
                public PluginArtifactHandle artifact(PluginArtifactDescriptor descriptor) {
                    return new DescriptorArtifactHandle(descriptor);
                }
            };

    private PluginValueWire() {}

    public static byte[] encode(PluginValue value, PluginValueBudget budget)
            throws PluginException {
        try {
            ApiValidation.nonNull(value, "value");
            ApiValidation.nonNull(budget, "budget");
            return encodeCanonical(value, budget);
        } catch (BudgetExceededException failure) {
            throw failure(PluginFailureCode.RESOURCE_EXHAUSTED, failure.getMessage());
        } catch (RuntimeException failure) {
            throw failure(PluginFailureCode.INVALID_INPUT, "invalid PluginValue");
        }
    }

    public static PluginValue decode(
            byte[] canonicalBytes,
            PluginValueBudget budget,
            PluginValueHandleResolver resolver) throws PluginException {
        try {
            ApiValidation.nonNull(canonicalBytes, "canonicalBytes");
            ApiValidation.nonNull(budget, "budget");
            ApiValidation.nonNull(resolver, "resolver");
            if (canonicalBytes.length > budget.maxCanonicalBytes()) {
                throw new BudgetExceededException("canonical value exceeds budget");
            }
            PluginValue descriptorSnapshot = decodeOnce(
                    canonicalBytes, budget, DESCRIPTOR_SNAPSHOT_RESOLVER);
            if (!Arrays.equals(canonicalBytes, encodeCanonical(descriptorSnapshot, budget))) {
                throw new IllegalArgumentException("non-canonical value encoding");
            }
            return decodeOnce(canonicalBytes, budget, resolver);
        } catch (BudgetExceededException failure) {
            throw failure(PluginFailureCode.RESOURCE_EXHAUSTED, failure.getMessage());
        } catch (PluginException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw failure(PluginFailureCode.INVALID_INPUT, "invalid canonical PluginValue bytes");
        }
    }

    private static byte[] encodeCanonical(PluginValue value, PluginValueBudget budget) {
        Counter counter = new Counter(budget);
        IdentityHashMap<PluginValue, MeasuredValue> measured = new IdentityHashMap<>();
        long encodedSize = measureValue(value, counter, measured, 1);
        if (encodedSize > Integer.MAX_VALUE) {
            throw new BudgetExceededException("canonical value exceeds budget");
        }
        ByteArrayOutputStream output = new ByteArrayOutputStream((int) encodedSize);
        encodeValue(value, output, measured);
        return output.toByteArray();
    }

    private static PluginValue decodeOnce(
            byte[] canonicalBytes,
            PluginValueBudget budget,
            PluginValueHandleResolver resolver) throws PluginException {
        Counter counter = new Counter(budget);
        Cursor input = new Cursor(canonicalBytes);
        PluginValue decoded = decodeValue(input, counter, resolver, 1);
        input.requireEnd();
        return decoded;
    }

    private static PluginException failure(PluginFailureCode code, String detail) {
        return new PluginException(code, detail);
    }

    private static void encodeValue(
            PluginValue value,
            ByteArrayOutputStream output,
            IdentityHashMap<PluginValue, MeasuredValue> measured) {
        MeasuredValue size = measured.get(value);
        output.write(tagCode(value.tag()));
        writeUvarint(output, size.payloadBytes());
        switch (value.tag()) {
            case NULL -> { }
            case BOOLEAN -> output.write(value.booleanValue() ? 1 : 0);
            case SIGNED -> writeBytes(output,
                    ByteBuffer.allocate(Long.BYTES).putLong(value.signedValue()).array());
            case UNSIGNED -> writeBytes(output,
                    ByteBuffer.allocate(Long.BYTES).putLong(value.unsignedBits()).array());
            case DECIMAL -> writeStringPayload(output, value.decimalValue(), null);
            case STRING -> writeStringPayload(output, value.stringValue(), null);
            case BYTES -> writeBytes(output, value.bytesValue());
            case LIST -> {
                List<PluginValue> values = value.listValue();
                writeUvarint(output, values.size());
                values.forEach(child -> encodeValue(child, output, measured));
            }
            case OBJECT -> {
                Map<String, PluginValue> values = value.objectValue();
                writeUvarint(output, values.size());
                values.forEach((key, child) -> {
                    writeString(output, key, null);
                    encodeValue(child, output, measured);
                });
            }
            case DOCUMENT_REF -> encodeDocument(
                    output, value.documentValue().descriptor(), null);
            case ARTIFACT_REF -> encodeArtifact(
                    output, value.artifactValue().descriptor(), null);
        }
    }

    private static long measureValue(
            PluginValue value,
            Counter counter,
            IdentityHashMap<PluginValue, MeasuredValue> measured,
            int depth) {
        counter.visit(depth);
        long payloadBytes = switch (value.tag()) {
            case NULL -> 0;
            case BOOLEAN -> 1;
            case SIGNED, UNSIGNED -> Long.BYTES;
            case DECIMAL -> measureStringPayload(value.decimalValue(), counter);
            case STRING -> measureStringPayload(value.stringValue(), counter);
            case BYTES -> {
                int length = value.byteValueLength();
                if (length > counter.budget.maxByteValueBytes()) {
                    throw new BudgetExceededException("byte value exceeds budget");
                }
                yield length;
            }
            case LIST -> {
                List<PluginValue> values = value.listValue();
                long bytes = uvarintSize(values.size());
                for (PluginValue child : values) {
                    bytes = addSize(bytes,
                            measureValue(child, counter, measured, depth + 1), counter);
                }
                yield bytes;
            }
            case OBJECT -> {
                long bytes = uvarintSize(value.objectValue().size());
                for (Map.Entry<String, PluginValue> entry : value.objectValue().entrySet()) {
                    bytes = addSize(bytes, measureString(entry.getKey(), counter), counter);
                    bytes = addSize(bytes,
                            measureValue(entry.getValue(), counter, measured, depth + 1), counter);
                }
                yield bytes;
            }
            case DOCUMENT_REF -> measureDocument(value.documentValue().descriptor(), counter);
            case ARTIFACT_REF -> measureArtifact(value.artifactValue().descriptor(), counter);
        };
        long totalBytes = addSize(1 + uvarintSize(payloadBytes), payloadBytes, counter);
        measured.put(value, new MeasuredValue(payloadBytes));
        return totalBytes;
    }

    private static long measureDocument(
            PluginDocumentDescriptor descriptor, Counter counter) {
        long size = measureString(descriptor.schemaId(), counter);
        size = addSize(size, measureVersion(descriptor.schemaVersion()), counter);
        size = addSize(size, measureString(descriptor.objectId(), counter), counter);
        size = addSize(size, 32, counter);
        return addSize(size, measureProvenance(descriptor.provenance(), counter), counter);
    }

    private static long measureArtifact(
            PluginArtifactDescriptor descriptor, Counter counter) {
        long size = measureString(descriptor.kindId(), counter);
        size = addSize(size, measureTarget(descriptor.target(), counter), counter);
        size = addSize(size, measureString(descriptor.objectId(), counter), counter);
        size = addSize(size, 32, counter);
        return addSize(size, measureProvenance(descriptor.provenance(), counter), counter);
    }

    private static long measureProvenance(PluginProvenance provenance, Counter counter) {
        long size = 1;
        size = addSize(size, measureExactPackage(provenance.producer(), counter), counter);
        size = addSize(size, 1, counter);
        if (provenance.sourceLabel().isPresent()) {
            size = addSize(size,
                    measureString(provenance.sourceLabel().orElseThrow(), counter), counter);
        }
        return size;
    }

    private static long measureExactPackage(ExactPackageRef exact, Counter counter) {
        long size = measureString(exact.release().stablePackage().publisherId(), counter);
        size = addSize(size,
                measureString(exact.release().stablePackage().packageId(), counter), counter);
        size = addSize(size, uvarintSize(exact.release().versionCode()), counter);
        size = addSize(size, measureTarget(exact.target(), counter), counter);
        return addSize(size, 32, counter);
    }

    private static long measureTarget(TargetVariant target, Counter counter) {
        long size = 2;
        size = addSize(size, measureString(target.abi(), counter), counter);
        size = addSize(size, measureString(target.variant(), counter), counter);
        size = addSize(size, uvarintSize(target.minimumPlatformVersion()), counter);
        return addSize(size, 1, counter);
    }

    private static long measureVersion(ContractVersion version) {
        return uvarintSize(version.major()) + uvarintSize(version.minor());
    }

    private static long measureString(String value, Counter counter) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        counter.checkString(bytes.length);
        return uvarintSize(bytes.length) + bytes.length;
    }

    private static long measureStringPayload(String value, Counter counter) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        counter.checkString(bytes.length);
        return bytes.length;
    }

    private static long addSize(long left, long right, Counter counter) {
        if (right > counter.budget.maxCanonicalBytes()
                || left > counter.budget.maxCanonicalBytes() - right) {
            throw new BudgetExceededException("canonical value exceeds budget");
        }
        return left + right;
    }

    private static int uvarintSize(long value) {
        if (value < 0) throw new IllegalArgumentException("uvarint value must be nonnegative");
        int bytes = 1;
        while ((value >>>= 7) != 0) bytes++;
        return bytes;
    }

    private static PluginValue decodeValue(
            Cursor input, Counter counter, PluginValueHandleResolver resolver, int depth)
            throws PluginException {
        counter.visit(depth);
        PluginValue.Tag tag = tagFromCode(input.readByte());
        Cursor payload = input.readSlice(input.readLength());
        PluginValue value = switch (tag) {
            case NULL -> PluginValue.nullValue();
            case BOOLEAN -> PluginValue.ofBoolean(payload.readBoolean());
            case SIGNED -> PluginValue.ofSigned(payload.readLong());
            case UNSIGNED -> PluginValue.ofUnsigned(payload.readLong());
            case DECIMAL -> PluginValue.ofDecimal(payload.readUtf8(payload.remaining(), counter));
            case STRING -> PluginValue.ofString(payload.readUtf8(payload.remaining(), counter));
            case BYTES -> {
                if (payload.remaining() > counter.budget.maxByteValueBytes()) {
                    throw new BudgetExceededException("byte value exceeds budget");
                }
                yield PluginValue.ofBytes(payload.readBytes(payload.remaining()));
            }
            case LIST -> {
                int count = payload.readLength();
                if (count > counter.remainingNodes()) {
                    throw new BudgetExceededException("list count exceeds value budget");
                }
                if (count > payload.remaining() / 2) {
                    throw new IllegalArgumentException("list count exceeds payload");
                }
                java.util.ArrayList<PluginValue> values = new java.util.ArrayList<>(count);
                for (int index = 0; index < count; index++) {
                    values.add(decodeValue(payload, counter, resolver, depth + 1));
                }
                yield PluginValue.ofList(values);
            }
            case OBJECT -> {
                int count = payload.readLength();
                if (count > counter.remainingNodes()) {
                    throw new BudgetExceededException("object count exceeds value budget");
                }
                if (count > payload.remaining() / 4) {
                    throw new IllegalArgumentException("object count exceeds payload");
                }
                LinkedHashMap<String, PluginValue> values = new LinkedHashMap<>();
                for (int index = 0; index < count; index++) {
                    String key = payload.readString(counter);
                    if (values.put(key, decodeValue(payload, counter, resolver, depth + 1)) != null) {
                        throw new IllegalArgumentException("duplicate object key");
                    }
                }
                yield PluginValue.ofObject(values);
            }
            case DOCUMENT_REF -> {
                PluginDocumentDescriptor descriptor = decodeDocument(payload, counter);
                yield PluginValue.ofDocument(resolveDocument(resolver, descriptor));
            }
            case ARTIFACT_REF -> {
                PluginArtifactDescriptor descriptor = decodeArtifact(payload, counter);
                yield PluginValue.ofArtifact(resolveArtifact(resolver, descriptor));
            }
        };
        payload.requireEnd();
        return value;
    }

    private static PluginDocumentHandle resolveDocument(
            PluginValueHandleResolver resolver,
            PluginDocumentDescriptor descriptor) throws PluginException {
        try {
            PluginDocumentHandle handle = resolver.document(descriptor);
            if (handle == null) {
                throw failure(PluginFailureCode.NOT_FOUND, "document handle not found");
            }
            PluginDocumentDescriptor resolved = handle.descriptor();
            if (resolved == null) {
                throw failure(PluginFailureCode.CONTRACT_FAILURE,
                        "resolved document descriptor is null");
            }
            if (!descriptor.equals(resolved)) {
                throw failure(PluginFailureCode.IDENTITY_MISMATCH,
                        "resolved document descriptor mismatch");
            }
            return handle;
        } catch (PluginException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw failure(PluginFailureCode.CONTRACT_FAILURE,
                    "document resolver contract failure");
        }
    }

    private static PluginArtifactHandle resolveArtifact(
            PluginValueHandleResolver resolver,
            PluginArtifactDescriptor descriptor) throws PluginException {
        try {
            PluginArtifactHandle handle = resolver.artifact(descriptor);
            if (handle == null) {
                throw failure(PluginFailureCode.NOT_FOUND, "artifact handle not found");
            }
            PluginArtifactDescriptor resolved = handle.descriptor();
            if (resolved == null) {
                throw failure(PluginFailureCode.CONTRACT_FAILURE,
                        "resolved artifact descriptor is null");
            }
            if (!descriptor.equals(resolved)) {
                throw failure(PluginFailureCode.IDENTITY_MISMATCH,
                        "resolved artifact descriptor mismatch");
            }
            return handle;
        } catch (PluginException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw failure(PluginFailureCode.CONTRACT_FAILURE,
                    "artifact resolver contract failure");
        }
    }

    private static PluginDocumentDescriptor decodeDocument(Cursor input, Counter counter) {
        return new PluginDocumentDescriptor(
                input.readString(counter),
                decodeVersion(input),
                input.readString(counter),
                decodeSha(input),
                decodeProvenance(input, counter));
    }

    private static PluginArtifactDescriptor decodeArtifact(Cursor input, Counter counter) {
        return new PluginArtifactDescriptor(
                input.readString(counter),
                decodeTarget(input, counter),
                input.readString(counter),
                decodeSha(input),
                decodeProvenance(input, counter));
    }

    private static PluginProvenance decodeProvenance(Cursor input, Counter counter) {
        ProvenanceKind kind = switch (input.readLength()) {
            case 0 -> ProvenanceKind.BUILTIN;
            case 1 -> ProvenanceKind.IMPORTED;
            case 2 -> ProvenanceKind.PREPARED;
            case 3 -> ProvenanceKind.RUNTIME;
            default -> throw new IllegalArgumentException("unknown provenance kind");
        };
        ExactPackageRef producer = decodeExactPackage(input, counter);
        Optional<String> sourceLabel = input.readBoolean()
                ? Optional.of(input.readString(counter)) : Optional.empty();
        return new PluginProvenance(kind, producer, sourceLabel);
    }

    private static ExactPackageRef decodeExactPackage(Cursor input, Counter counter) {
        StablePackageRef stable = new StablePackageRef(
                input.readString(counter), input.readString(counter));
        PackageReleaseRef release = new PackageReleaseRef(stable, input.readUvarint());
        return new ExactPackageRef(release, decodeTarget(input, counter), decodeSha(input));
    }

    private static TargetVariant decodeTarget(Cursor input, Counter counter) {
        PluginPlatform platform = switch (input.readLength()) {
            case 0 -> PluginPlatform.ANDROID;
            case 1 -> PluginPlatform.DESKTOP_LINUX;
            case 2 -> PluginPlatform.DESKTOP_MACOS;
            case 3 -> PluginPlatform.DESKTOP_WINDOWS;
            case 4 -> PluginPlatform.UNIVERSAL;
            default -> throw new IllegalArgumentException("unknown platform");
        };
        PluginArchitecture architecture = switch (input.readLength()) {
            case 0 -> PluginArchitecture.ARM64;
            case 1 -> PluginArchitecture.ARMV7;
            case 2 -> PluginArchitecture.X86;
            case 3 -> PluginArchitecture.X86_64;
            case 4 -> PluginArchitecture.UNIVERSAL;
            default -> throw new IllegalArgumentException("unknown architecture");
        };
        return new TargetVariant(
                platform,
                architecture,
                input.readString(counter),
                input.readString(counter),
                input.readLength(),
                input.readBoolean());
    }

    private static ContractVersion decodeVersion(Cursor input) {
        return new ContractVersion(input.readLength(), input.readLength());
    }

    private static Sha256 decodeSha(Cursor input) {
        return new Sha256(java.util.HexFormat.of().formatHex(input.readBytes(32)));
    }

    private static int tagCode(PluginValue.Tag tag) {
        return switch (tag) {
            case NULL -> 0x00;
            case BOOLEAN -> 0x01;
            case SIGNED -> 0x02;
            case UNSIGNED -> 0x03;
            case DECIMAL -> 0x04;
            case STRING -> 0x05;
            case BYTES -> 0x06;
            case LIST -> 0x07;
            case OBJECT -> 0x08;
            case DOCUMENT_REF -> 0x09;
            case ARTIFACT_REF -> 0x0a;
        };
    }

    private static PluginValue.Tag tagFromCode(int code) {
        return switch (code) {
            case 0x00 -> PluginValue.Tag.NULL;
            case 0x01 -> PluginValue.Tag.BOOLEAN;
            case 0x02 -> PluginValue.Tag.SIGNED;
            case 0x03 -> PluginValue.Tag.UNSIGNED;
            case 0x04 -> PluginValue.Tag.DECIMAL;
            case 0x05 -> PluginValue.Tag.STRING;
            case 0x06 -> PluginValue.Tag.BYTES;
            case 0x07 -> PluginValue.Tag.LIST;
            case 0x08 -> PluginValue.Tag.OBJECT;
            case 0x09 -> PluginValue.Tag.DOCUMENT_REF;
            case 0x0a -> PluginValue.Tag.ARTIFACT_REF;
            default -> throw new IllegalArgumentException("unknown value tag");
        };
    }

    private static void encodeDocument(
            ByteArrayOutputStream out, PluginDocumentDescriptor descriptor, Counter counter) {
        writeString(out, descriptor.schemaId(), counter);
        writeVersion(out, descriptor.schemaVersion());
        writeString(out, descriptor.objectId(), counter);
        writeSha(out, descriptor.contentSha256());
        writeProvenance(out, descriptor.provenance(), counter);
    }

    private static void encodeArtifact(
            ByteArrayOutputStream out, PluginArtifactDescriptor descriptor, Counter counter) {
        writeString(out, descriptor.kindId(), counter);
        writeTarget(out, descriptor.target(), counter);
        writeString(out, descriptor.objectId(), counter);
        writeSha(out, descriptor.contentSha256());
        writeProvenance(out, descriptor.provenance(), counter);
    }

    private static void writeProvenance(
            ByteArrayOutputStream out, PluginProvenance provenance, Counter counter) {
        writeUvarint(out, switch (provenance.kind()) {
            case BUILTIN -> 0;
            case IMPORTED -> 1;
            case PREPARED -> 2;
            case RUNTIME -> 3;
        });
        writeExactPackage(out, provenance.producer(), counter);
        out.write(provenance.sourceLabel().isPresent() ? 1 : 0);
        provenance.sourceLabel().ifPresent(value -> writeString(out, value, counter));
    }

    private static void writeExactPackage(
            ByteArrayOutputStream out, ExactPackageRef exact, Counter counter) {
        writeString(out, exact.release().stablePackage().publisherId(), counter);
        writeString(out, exact.release().stablePackage().packageId(), counter);
        writeUvarint(out, exact.release().versionCode());
        writeTarget(out, exact.target(), counter);
        writeSha(out, exact.semanticContentRoot());
    }

    private static void writeTarget(ByteArrayOutputStream out, TargetVariant target, Counter counter) {
        writeUvarint(out, switch (target.platform()) {
            case ANDROID -> 0;
            case DESKTOP_LINUX -> 1;
            case DESKTOP_MACOS -> 2;
            case DESKTOP_WINDOWS -> 3;
            case UNIVERSAL -> 4;
        });
        writeUvarint(out, switch (target.architecture()) {
            case ARM64 -> 0;
            case ARMV7 -> 1;
            case X86 -> 2;
            case X86_64 -> 3;
            case UNIVERSAL -> 4;
        });
        writeString(out, target.abi(), counter);
        writeString(out, target.variant(), counter);
        writeUvarint(out, target.minimumPlatformVersion());
        out.write(target.dataOnly() ? 1 : 0);
    }

    private static void writeVersion(ByteArrayOutputStream out, ContractVersion version) {
        writeUvarint(out, version.major());
        writeUvarint(out, version.minor());
    }

    private static void writeSha(ByteArrayOutputStream out, Sha256 sha) {
        for (int index = 0; index < sha.value().length(); index += 2) {
            out.write(Integer.parseInt(sha.value().substring(index, index + 2), 16));
        }
    }

    private static void writeStringPayload(ByteArrayOutputStream out, String value, Counter counter) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (counter != null) counter.checkString(bytes.length);
        writeBytes(out, bytes);
    }

    private static void writeString(ByteArrayOutputStream out, String value, Counter counter) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (counter != null) counter.checkString(bytes.length);
        writeUvarint(out, bytes.length);
        writeBytes(out, bytes);
    }

    private static void writeUvarint(ByteArrayOutputStream out, long value) {
        if (value < 0) throw new IllegalArgumentException("uvarint value must be nonnegative");
        do {
            int next = (int) (value & 0x7f);
            value >>>= 7;
            out.write(value == 0 ? next : next | 0x80);
        } while (value != 0);
    }

    private static void writeBytes(ByteArrayOutputStream out, byte[] bytes) {
        out.writeBytes(bytes);
    }

    private static final class Counter {
        private final PluginValueBudget budget;
        private long nodes;

        private Counter(PluginValueBudget budget) {
            this.budget = budget;
        }

        private void visit(int depth) {
            if (depth > budget.maxDepth() || ++nodes > budget.maxNodes()) {
                throw new BudgetExceededException("value graph exceeds budget");
            }
        }

        private void checkString(long bytes) {
            if (bytes > budget.maxStringUtf8Bytes()) {
                throw new BudgetExceededException("string exceeds budget");
            }
        }

        private long remainingNodes() {
            return budget.maxNodes() - nodes;
        }
    }

    private static final class BudgetExceededException extends IllegalArgumentException {
        private BudgetExceededException(String message) {
            super(message);
        }
    }

    private record MeasuredValue(long payloadBytes) {}

    private record DescriptorDocumentHandle(PluginDocumentDescriptor descriptor)
            implements PluginDocumentHandle {
        @Override
        public java.io.InputStream openStream() {
            throw new UnsupportedOperationException("descriptor snapshot has no content stream");
        }
    }

    private record DescriptorArtifactHandle(PluginArtifactDescriptor descriptor)
            implements PluginArtifactHandle {
        @Override
        public java.io.InputStream openStream() {
            throw new UnsupportedOperationException("descriptor snapshot has no content stream");
        }

        @Override
        public MaterializedArtifactLease materializeReadOnly() {
            throw new UnsupportedOperationException("descriptor snapshot cannot be materialized");
        }
    }

    private static final class Cursor {
        private final byte[] bytes;
        private int position;

        private Cursor(byte[] bytes) {
            this.bytes = bytes;
        }

        private int remaining() {
            return bytes.length - position;
        }

        private int readByte() {
            if (remaining() < 1) throw new IllegalArgumentException("truncated value encoding");
            return Byte.toUnsignedInt(bytes[position++]);
        }

        private boolean readBoolean() {
            return switch (readByte()) {
                case 0 -> false;
                case 1 -> true;
                default -> throw new IllegalArgumentException("invalid boolean encoding");
            };
        }

        private long readLong() {
            return ByteBuffer.wrap(readBytes(Long.BYTES)).getLong();
        }

        private long readUvarint() {
            long value = 0;
            for (int shift = 0; shift <= 56; shift += 7) {
                int next = readByte();
                value |= (long) (next & 0x7f) << shift;
                if ((next & 0x80) == 0) return value;
            }
            throw new IllegalArgumentException("uvarint overflow");
        }

        private int readLength() {
            long value = readUvarint();
            if (value > Integer.MAX_VALUE) throw new IllegalArgumentException("length overflow");
            return (int) value;
        }

        private byte[] readBytes(int length) {
            if (length < 0 || length > remaining()) {
                throw new IllegalArgumentException("truncated value encoding");
            }
            byte[] value = Arrays.copyOfRange(bytes, position, position + length);
            position += length;
            return value;
        }

        private Cursor readSlice(int length) {
            return new Cursor(readBytes(length));
        }

        private String readString(Counter counter) {
            return readUtf8(readLength(), counter);
        }

        private String readUtf8(int length, Counter counter) {
            counter.checkString(length);
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(readBytes(length))).toString();
            } catch (CharacterCodingException exception) {
                throw new IllegalArgumentException("invalid UTF-8", exception);
            }
        }

        private void requireEnd() {
            if (remaining() != 0) throw new IllegalArgumentException("trailing value bytes");
        }
    }
}
