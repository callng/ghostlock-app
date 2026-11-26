package com.ghostlock.plugin.api.v2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

final class RawMemoryAdapter implements RawMemoryCapability {
    private static final String CONTRACT_ID = "ghostlock.raw-memory";
    private static final ContractVersion CONTRACT_VERSION = new ContractVersion(1, 0);
    private static final List<String> OPERATIONS = List.of(
            "address-spaces", "read", "write", "allocate", "query",
            "region-read", "region-write", "region-free");

    private final PluginCapabilityHandle handle;
    private final List<Region> regions = new ArrayList<>();
    private final AtomicBoolean invoking = new AtomicBoolean();
    private List<RawAddressSpace> addressSpaces;
    private volatile boolean closed;
    private boolean closing;
    private boolean ownershipUnknown;
    private boolean tainted;

    RawMemoryAdapter(PluginCapabilityHandle handle) {
        this.handle = handle;
    }

    static void validateDescriptor(PluginCapabilityDescriptor descriptor) throws PluginException {
        ApiValidation.nonNull(descriptor, "descriptor");
        ExactExportRef export = descriptor.export();
        if (!CONTRACT_ID.equals(export.contractId()) || !CONTRACT_VERSION.equals(export.contractVersion())) {
            throw new PluginException(PluginFailureCode.UNSUPPORTED_API,
                    "capability is not ghostlock.raw-memory/v1.0");
        }
        Map<String, CapabilityOperationDescriptor> actual = new LinkedHashMap<>();
        for (CapabilityOperationDescriptor operation : descriptor.operations()) {
            actual.put(operation.operationId(), operation);
        }
        if (!actual.keySet().equals(new LinkedHashSet<>(OPERATIONS))) {
            throw new PluginException(PluginFailureCode.CONTRACT_FAILURE,
                    "raw-memory operation set mismatch");
        }
        for (String operationId : OPERATIONS) {
            CapabilityOperationDescriptor operation = actual.get(operationId);
            String prefix = "ghostlock.raw-memory." + operationId;
            if (!(prefix + ".request/v1").equals(operation.requestSchemaId())
                    || !(prefix + ".response/v1").equals(operation.responseSchemaId())) {
                throw new PluginException(PluginFailureCode.CONTRACT_FAILURE,
                        "raw-memory operation schema mismatch");
            }
        }
    }

    @Override
    public PluginCapabilityDescriptor descriptor() {
        return handle.descriptor();
    }

    @Override
    public List<RawAddressSpace> addressSpaces() throws PluginException {
        ensureOpen();
        if (addressSpaces == null) {
            CapabilityResult result = invoke("address-spaces", PluginValue.nullValue());
            PluginValue response = completedReadOnly(result);
            List<RawAddressSpace> parsed = new ArrayList<>();
            try {
                for (PluginValue item : response.listValue()) {
                    Map<String, PluginValue> object = exactObject(item, Set.of(
                            "id", "targetIdentity", "addressWidth", "byteOrder", "minimumAlignment",
                            "maxTransfer", "readable", "writable", "allocatable", "externalAbsoluteAddress"));
                    parsed.add(new RawAddressSpace(
                            new RawAddressSpaceId(string(object, "id")),
                            string(object, "targetIdentity"),
                            exactInt(signed(object, "addressWidth"), "addressWidth"),
                            ByteOrder.valueOf(string(object, "byteOrder")),
                            positiveUnsigned(object, "minimumAlignment"),
                            exactInt(positiveUnsigned(object, "maxTransfer"), "maxTransfer"),
                            bool(object, "readable"),
                            bool(object, "writable"),
                            bool(object, "allocatable"),
                            bool(object, "externalAbsoluteAddress")));
                }
                ApiValidation.unique(parsed.stream().map(space -> space.id().value()).toList(),
                        "raw address-space ids");
            } catch (PluginException failure) {
                throw failure;
            } catch (RuntimeException failure) {
                throw contract("malformed address-spaces response");
            }
            addressSpaces = List.copyOf(parsed);
        }
        return addressSpaces;
    }

    @Override
    public RawTransferResult read(RawAddressSpaceId space, UnsignedAddress address, int length)
            throws PluginException {
        RawAddressSpace facts = validateTransfer(space, address, length);
        if (!facts.readable()) throw refused("address space is not readable");
        return transfer(invoke("read", object(Map.of(
                "space", PluginValue.ofString(space.value()),
                "address", PluginValue.ofUnsigned(address.bits()),
                "length", PluginValue.ofUnsigned(length)))), true, length);
    }

    @Override
    public RawTransferResult write(RawAddressSpaceId space, UnsignedAddress address, byte[] bytes)
            throws PluginException {
        ApiValidation.nonNull(bytes, "bytes");
        RawAddressSpace facts = validateTransfer(space, address, bytes.length);
        if (!facts.writable()) throw refused("address space is not writable");
        return transfer(invoke("write", object(Map.of(
                "space", PluginValue.ofString(space.value()),
                "address", PluginValue.ofUnsigned(address.bits()),
                "bytes", PluginValue.ofBytes(bytes)))), false, bytes.length);
    }

    @Override
    public OwnedMemoryRegion allocate(RawAddressSpaceId space, long length, long alignment)
            throws PluginException {
        ensureOpen();
        RawAddressSpace facts = findSpace(space);
        if (!facts.allocatable()) throw refused("address space is not allocatable");
        if (length <= 0 || alignment <= 0 || (alignment & (alignment - 1)) != 0) {
            throw new PluginException(PluginFailureCode.INVALID_INPUT, "invalid allocation geometry");
        }
        CapabilityResult result = invoke("allocate", object(Map.of(
                "space", PluginValue.ofString(space.value()),
                "length", PluginValue.ofUnsigned(length),
                "alignment", PluginValue.ofUnsigned(alignment))));
        if (result.completion() == CapabilityCompletion.UNKNOWN) {
            ownershipUnknown = true;
            PluginException failure = new PluginException(PluginFailureCode.UNKNOWN_EFFECT,
                    "allocation ownership is unknown");
            closeAfterUnknownAllocation(failure);
            throw failure;
        }
        PluginValue response = completed(result);
        Map<String, PluginValue> object = exactObject(response, Set.of("regionToken", "facts"));
        String token = string(object, "regionToken");
        RawRegionFacts regionFacts = regionFacts(object.get("facts"));
        if (!regionFacts.owned() || !regionFacts.space().equals(space)) {
            throw contract("allocated region facts mismatch");
        }
        Region region = new Region(token, regionFacts);
        regions.add(region);
        return region;
    }

    @Override
    public RawRegionFacts query(RawAddressSpaceId space, UnsignedAddress address)
            throws PluginException {
        ensureOpen();
        validateAddress(findSpace(space), address);
        CapabilityResult result = invoke("query", object(Map.of(
                "space", PluginValue.ofString(space.value()),
                "address", PluginValue.ofUnsigned(address.bits()))));
        RawRegionFacts facts = regionFacts(completedReadOnly(result));
        if (!facts.space().equals(space)) throw contract("query region address-space mismatch");
        return facts;
    }

    @Override
    public void requestStop() {
        if (!closed) handle.requestStop();
    }

    @Override
    public void close() throws PluginException {
        if (closed) return;
        if (closing) throw contract("concurrent raw-memory close");
        closing = true;
        PluginException first = null;
        for (int index = regions.size() - 1; index >= 0; index--) {
            try {
                regions.get(index).closeFromParent();
            } catch (PluginException | RuntimeException failure) {
                PluginException cleanup = cleanupFailure("owned region cleanup failed", failure);
                if (first == null) first = cleanup; else first.addSuppressed(cleanup);
            }
        }
        try {
            handle.close();
        } catch (PluginException | RuntimeException failure) {
            PluginException cleanup = cleanupFailure("raw-memory session cleanup failed", failure);
            if (first == null) first = cleanup; else first.addSuppressed(cleanup);
        }
        closed = true;
        closing = false;
        if (first != null) throw first;
    }

    private RawAddressSpace validateTransfer(
            RawAddressSpaceId space, UnsignedAddress address, int length)
            throws PluginException {
        ensureOpen();
        if (length < 0) throw new PluginException(PluginFailureCode.INVALID_INPUT, "negative transfer length");
        RawAddressSpace facts = findSpace(space);
        validateAddress(facts, address);
        if (length > facts.maxTransfer()) {
            throw new PluginException(PluginFailureCode.INVALID_INPUT, "transfer exceeds maxTransfer");
        }
        if (Long.remainderUnsigned(address.bits(), facts.minimumAlignment()) != 0) {
            throw new PluginException(PluginFailureCode.INVALID_INPUT, "address is misaligned");
        }
        validateAddressRange(address, length);
        return facts;
    }

    private static void validateAddressRange(UnsignedAddress address, int length) throws PluginException {
        if (length == 0) return;
        long last = address.bits() + (length - 1L);
        if (Long.compareUnsigned(last, address.bits()) < 0
                || (address.width() == 32 && Long.compareUnsigned(last, 0xffffffffL) > 0)) {
            throw new PluginException(PluginFailureCode.INVALID_INPUT, "transfer address overflows width");
        }
    }

    private void validateAddress(RawAddressSpace facts, UnsignedAddress address) throws PluginException {
        ApiValidation.nonNull(address, "address");
        if (facts.addressWidth() != address.width()) {
            throw new PluginException(PluginFailureCode.INVALID_INPUT, "address width mismatch");
        }
    }

    private RawAddressSpace findSpace(RawAddressSpaceId id) throws PluginException {
        ApiValidation.nonNull(id, "space");
        return addressSpaces().stream().filter(space -> space.id().equals(id)).findFirst()
                .orElseThrow(() -> new PluginException(PluginFailureCode.NOT_FOUND,
                        "unknown address space"));
    }

    private CapabilityResult invoke(String operationId, PluginValue request) throws PluginException {
        ensureOpen();
        if (!invoking.compareAndSet(false, true)) {
            throw contract("concurrent raw-memory invocation");
        }
        try {
            CapabilityResult result = handle.invoke(operationId, request);
            if (result == null) throw contract("capability returned null result");
            return result;
        } finally {
            invoking.set(false);
        }
    }

    private PluginValue completedReadOnly(CapabilityResult result) throws PluginException {
        if (result.completion() == CapabilityCompletion.UNKNOWN) {
            throw new PluginException(PluginFailureCode.IO_FAILURE, "unknown read result");
        }
        return completed(result);
    }

    private PluginValue completed(CapabilityResult result) throws PluginException {
        return switch (result.completion()) {
            case COMPLETED -> result.value();
            case REFUSED -> throw new PluginException(PluginFailureCode.OPERATION_REFUSED,
                    "raw-memory operation refused");
            case FAILED -> throw new PluginException(PluginFailureCode.IO_FAILURE,
                    "raw-memory operation failed");
            case CANCELLED -> throw new PluginException(PluginFailureCode.CANCELLED,
                    "raw-memory operation cancelled");
            case UNKNOWN -> throw new PluginException(PluginFailureCode.UNKNOWN_EFFECT,
                    "raw-memory operation effect unknown");
        };
    }

    private RawTransferResult transfer(CapabilityResult result, boolean read, int expectedRequested)
            throws PluginException {
        PluginValue value = result.completion() == CapabilityCompletion.UNKNOWN
                ? result.value() : completed(result);
        Map<String, PluginValue> object = exactObject(value, Set.of(
                "requested", "transferred", "bytes", "partial", "error", "nativeStatus", "effect"));
        int requested = exactInt(unsigned(object, "requested"), "requested");
        int transferred = exactInt(unsigned(object, "transferred"), "transferred");
        byte[] bytes = bytes(object, "bytes");
        if (requested != expectedRequested) throw contract("transfer requested count mismatch");
        if (!read && bytes.length != 0) throw contract("write transfer returned bytes");
        if (read && bytes.length != transferred) throw contract("read transfer byte count mismatch");
        RawTransferResult parsed;
        try {
            parsed = new RawTransferResult(
                    requested,
                    transferred,
                    bytes,
                    bool(object, "partial"),
                    RawErrorCategory.valueOf(string(object, "error")),
                    optionalSigned(object.get("nativeStatus")),
                    EffectCertainty.valueOf(string(object, "effect")));
        } catch (IllegalArgumentException exception) {
            throw contract("malformed transfer response");
        }
        if (result.completion() == CapabilityCompletion.UNKNOWN
                && parsed.effect() != EffectCertainty.UNKNOWN) {
            throw contract("UNKNOWN transfer must preserve unknown effect");
        }
        return parsed;
    }

    private void closeAfterUnknownAllocation(PluginException primary) {
        for (int index = regions.size() - 1; index >= 0; index--) {
            PluginException cleanup = regions.get(index).terminalFreeAfterUnknown();
            if (cleanup != null) primary.addSuppressed(cleanup);
        }
        try {
            handle.close();
        } catch (PluginException cleanup) {
            primary.addSuppressed(cleanup);
        }
        closed = true;
    }

    private void ensureOpen() throws PluginException {
        if (closed || ownershipUnknown || (tainted && !closing)) {
            throw new PluginException(PluginFailureCode.NOT_READY, "raw-memory capability is closed");
        }
    }

    private static PluginException refused(String detail) {
        return new PluginException(PluginFailureCode.OPERATION_REFUSED, detail);
    }

    private static PluginException cleanupFailure(String detail, Throwable cause) {
        PluginException cleanup = new PluginException(PluginFailureCode.CLEANUP_FAILURE, detail);
        cleanup.addSuppressed(cause);
        return cleanup;
    }

    private PluginException contract(String detail) {
        tainted = true;
        return new PluginException(PluginFailureCode.CONTRACT_FAILURE, detail);
    }

    private static PluginValue object(Map<String, PluginValue> values) {
        return PluginValue.ofObject(values);
    }

    private Map<String, PluginValue> exactObject(PluginValue value, Set<String> keys)
            throws PluginException {
        try {
            Map<String, PluginValue> object = value.objectValue();
            if (!object.keySet().equals(keys)) throw new IllegalArgumentException();
            return object;
        } catch (RuntimeException exception) {
            throw contract("malformed raw-memory object");
        }
    }

    private String string(Map<String, PluginValue> object, String key) throws PluginException {
        try { return object.get(key).stringValue(); }
        catch (RuntimeException exception) { throw contract("expected string field " + key); }
    }

    private boolean bool(Map<String, PluginValue> object, String key) throws PluginException {
        try { return object.get(key).booleanValue(); }
        catch (RuntimeException exception) { throw contract("expected boolean field " + key); }
    }

    private long signed(Map<String, PluginValue> object, String key) throws PluginException {
        try { return object.get(key).signedValue(); }
        catch (RuntimeException exception) { throw contract("expected signed field " + key); }
    }

    private long unsigned(Map<String, PluginValue> object, String key) throws PluginException {
        try { return object.get(key).unsignedBits(); }
        catch (RuntimeException exception) { throw contract("expected unsigned field " + key); }
    }

    private long positiveUnsigned(Map<String, PluginValue> object, String key)
            throws PluginException {
        long value = unsigned(object, key);
        if (value <= 0) throw contract("expected positive unsigned field " + key);
        return value;
    }

    private byte[] bytes(Map<String, PluginValue> object, String key) throws PluginException {
        try { return object.get(key).bytesValue(); }
        catch (RuntimeException exception) { throw contract("expected bytes field " + key); }
    }

    private int exactInt(long value, String name) throws PluginException {
        if (value < 0 || value > Integer.MAX_VALUE) throw contract(name + " exceeds int range");
        return (int) value;
    }

    private OptionalLong optionalSigned(PluginValue value) throws PluginException {
        try {
            return value.tag() == PluginValue.Tag.NULL
                    ? OptionalLong.empty() : OptionalLong.of(value.signedValue());
        } catch (RuntimeException exception) {
            throw contract("nativeStatus must be NULL or SIGNED");
        }
    }

    private RawRegionFacts regionFacts(PluginValue value) throws PluginException {
        Map<String, PluginValue> object = exactObject(value,
                Set.of("space", "base", "length", "owned", "readable", "writable"));
        RawAddressSpaceId space = new RawAddressSpaceId(string(object, "space"));
        long base = unsigned(object, "base");
        int width = findSpace(space).addressWidth();
        try {
            return new RawRegionFacts(
                    space,
                    new UnsignedAddress(width, base),
                    unsigned(object, "length"),
                    bool(object, "owned"),
                    bool(object, "readable"),
                    bool(object, "writable"));
        } catch (IllegalArgumentException exception) {
            throw contract("malformed region facts");
        }
    }

    private final class Region implements OwnedMemoryRegion {
        private final String token;
        private final RawRegionFacts facts;
        private RegionState state = RegionState.ALLOCATED;
        private PluginException terminalCloseFailure;
        private boolean terminalFailureReportedToParent;

        private Region(String token, RawRegionFacts facts) {
            this.token = token;
            this.facts = facts;
        }

        @Override
        public RawRegionFacts facts() {
            if (state != RegionState.ALLOCATED) {
                throw new IllegalStateException("owned region is not allocated");
            }
            return facts;
        }

        @Override
        public RawTransferResult read(long offset, int length) throws PluginException {
            ensureAllocated();
            validateRegionRange(offset, length);
            return transfer(invoke("region-read", object(Map.of(
                    "regionToken", PluginValue.ofString(token),
                    "offset", PluginValue.ofUnsigned(offset),
                    "length", PluginValue.ofUnsigned(length)))), true, length);
        }

        @Override
        public RawTransferResult write(long offset, byte[] bytes) throws PluginException {
            ensureAllocated();
            ApiValidation.nonNull(bytes, "bytes");
            validateRegionRange(offset, bytes.length);
            return transfer(invoke("region-write", object(Map.of(
                    "regionToken", PluginValue.ofString(token),
                    "offset", PluginValue.ofUnsigned(offset),
                    "bytes", PluginValue.ofBytes(bytes)))), false, bytes.length);
        }

        @Override
        public void free() throws PluginException {
            if (state == RegionState.FREED) return;
            ensureAllocated();
            CapabilityResult result = invoke("region-free",
                    object(Map.of("regionToken", PluginValue.ofString(token))));
            switch (result.completion()) {
                case COMPLETED -> {
                    if (result.value().tag() != PluginValue.Tag.NULL) throw contract("region-free must return NULL");
                    state = RegionState.FREED;
                }
                case REFUSED -> throw refused("region free refused");
                case FAILED -> throw new PluginException(PluginFailureCode.IO_FAILURE, "region free failed");
                case CANCELLED -> {
                    state = RegionState.FREE_UNKNOWN;
                    terminalCloseFailure = new PluginException(
                            PluginFailureCode.CANCELLED, "region free cancelled");
                    throw terminalCloseFailure;
                }
                case UNKNOWN -> {
                    state = RegionState.FREE_UNKNOWN;
                    terminalCloseFailure = new PluginException(
                            PluginFailureCode.UNKNOWN_EFFECT, "region free effect unknown");
                    throw terminalCloseFailure;
                }
            }
        }

        @Override
        public void close() throws PluginException {
            try {
                closeRegion(false);
            } catch (PluginException | RuntimeException failure) {
                throw cleanupFailure("owned region cleanup failed", failure);
            }
        }

        private void closeFromParent() throws PluginException {
            closeRegion(true);
        }

        private void closeRegion(boolean fromParent) throws PluginException {
            if (state == RegionState.CLOSED) return;
            if (state == RegionState.CLOSED_FAILED || state == RegionState.CLOSED_UNKNOWN) {
                reportTerminalFailureToParent(fromParent);
                return;
            }
            if (state == RegionState.FREE_UNKNOWN) {
                state = RegionState.CLOSED_UNKNOWN;
                reportTerminalFailureToParent(fromParent);
                if (!fromParent) throw terminalCloseFailure;
                return;
            }
            if (state == RegionState.FREED) {
                state = RegionState.CLOSED;
                return;
            }
            try {
                free();
                state = RegionState.CLOSED;
            } catch (PluginException failure) {
                terminalCloseFailure = failure;
                state = failure.code() == PluginFailureCode.CANCELLED
                                || failure.code() == PluginFailureCode.UNKNOWN_EFFECT
                        ? RegionState.CLOSED_UNKNOWN : RegionState.CLOSED_FAILED;
                terminalFailureReportedToParent = fromParent;
                throw failure;
            }
        }

        private void reportTerminalFailureToParent(boolean fromParent) throws PluginException {
            if (fromParent && !terminalFailureReportedToParent) {
                terminalFailureReportedToParent = true;
                throw terminalCloseFailure;
            }
        }

        private PluginException terminalFreeAfterUnknown() {
            if (state != RegionState.ALLOCATED) return null;
            try {
                CapabilityResult result = handle.invoke("region-free",
                        object(Map.of("regionToken", PluginValue.ofString(token))));
                if (result == null) {
                    state = RegionState.CLOSED_FAILED;
                    return new PluginException(PluginFailureCode.CLEANUP_FAILURE,
                            "named region cleanup returned null result");
                }
                return switch (result.completion()) {
                    case COMPLETED -> {
                        if (result.value().tag() == PluginValue.Tag.NULL) {
                            state = RegionState.CLOSED;
                            yield null;
                        }
                        state = RegionState.CLOSED_FAILED;
                        yield new PluginException(PluginFailureCode.CLEANUP_FAILURE,
                                "named region cleanup returned malformed result");
                    }
                    case REFUSED, FAILED -> {
                        state = RegionState.CLOSED_FAILED;
                        yield new PluginException(PluginFailureCode.CLEANUP_FAILURE,
                                "named region cleanup failed");
                    }
                    case CANCELLED, UNKNOWN -> {
                        state = RegionState.CLOSED_UNKNOWN;
                        yield new PluginException(PluginFailureCode.UNKNOWN_EFFECT,
                                "named region cleanup effect unknown");
                    }
                };
            } catch (PluginException | RuntimeException failure) {
                state = RegionState.CLOSED_FAILED;
                PluginException cleanup = new PluginException(
                        PluginFailureCode.CLEANUP_FAILURE, "named region cleanup threw");
                cleanup.addSuppressed(failure);
                return cleanup;
            }
        }

        private void ensureAllocated() throws PluginException {
            if (state != RegionState.ALLOCATED) {
                throw new PluginException(PluginFailureCode.NOT_READY, "owned region is not allocated");
            }
        }

        private void validateRegionRange(long offset, int length) throws PluginException {
            if (offset < 0 || length < 0 || offset > facts.length()
                    || length > facts.length() - offset) {
                throw new PluginException(PluginFailureCode.INVALID_INPUT, "region range is outside allocation");
            }
            RawAddressSpace space = findSpace(facts.space());
            if (length > space.maxTransfer()) {
                throw new PluginException(PluginFailureCode.INVALID_INPUT, "transfer exceeds maxTransfer");
            }
            long address = facts.base().bits() + offset;
            if (offset != 0 && Long.compareUnsigned(address, facts.base().bits()) < 0) {
                throw new PluginException(PluginFailureCode.INVALID_INPUT, "region address overflows width");
            }
            UnsignedAddress absolute;
            try {
                absolute = new UnsignedAddress(facts.base().width(), address);
            } catch (IllegalArgumentException failure) {
                throw new PluginException(PluginFailureCode.INVALID_INPUT, "region address overflows width");
            }
            if (Long.remainderUnsigned(absolute.bits(), space.minimumAlignment()) != 0) {
                throw new PluginException(PluginFailureCode.INVALID_INPUT, "address is misaligned");
            }
            validateAddressRange(absolute, length);
        }
    }

    private enum RegionState {
        ALLOCATED,
        FREED,
        FREE_UNKNOWN,
        CLOSED,
        CLOSED_FAILED,
        CLOSED_UNKNOWN
    }
}
