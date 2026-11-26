package com.ghostlock.plugin.api.v2;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.Test;

public final class RawMemoryTest {
    @Test
    public void validatesAndOwnsGenericHandle() throws Exception {
        FakeHandle invalid = new FakeHandle(descriptor("wrong.contract", operations()));
        PluginException failure = assertThrows(PluginException.class, () -> RawMemory.open(invalid));
        assertEquals(PluginFailureCode.UNSUPPORTED_API, failure.code());
        assertEquals(1, invalid.closeCount);

        List<CapabilityOperationDescriptor> missing = new ArrayList<>(operations());
        missing.remove(missing.size() - 1);
        FakeHandle malformed = new FakeHandle(descriptor("ghostlock.raw-memory", missing));
        failure = assertThrows(PluginException.class, () -> RawMemory.open(malformed));
        assertEquals(PluginFailureCode.CONTRACT_FAILURE, failure.code());
        assertEquals(1, malformed.closeCount);
    }

    @Test
    public void typedReadAndUnknownWritePreserveTransferFacts() throws Exception {
        FakeHandle handle = readyHandle();
        handle.enqueue("read", completed(transfer(4, 4, new byte[] {1, 2, 3, 4}, false,
                RawErrorCategory.NONE, EffectCertainty.NONE)));
        handle.enqueue("write", unknown(transfer(4, 2, new byte[0], true,
                RawErrorCategory.PARTIAL, EffectCertainty.UNKNOWN)));
        RawMemoryCapability raw = RawMemory.open(handle);
        RawAddressSpaceId id = new RawAddressSpaceId("kernel");
        RawTransferResult read = raw.read(id, new UnsignedAddress(64, 0x1000), 4);
        assertArrayEquals(new byte[] {1, 2, 3, 4}, read.bytes());
        RawTransferResult write = raw.write(id, new UnsignedAddress(64, 0x1000), new byte[4]);
        assertEquals(2, write.transferred());
        assertTrue(write.partial());
        assertEquals(EffectCertainty.UNKNOWN, write.effect());
        raw.close();
        assertEquals(1, handle.closeCount);
    }

    @Test
    public void unknownAllocationClosesNamedChildrenAndParent() throws Exception {
        FakeHandle handle = readyHandle();
        handle.enqueue("allocate", completed(PluginValue.ofObject(Map.of(
                "regionToken", PluginValue.ofString("region-1"),
                "facts", regionFacts("kernel", 0x2000, 16)))));
        handle.enqueue("allocate", unknown(PluginValue.nullValue()));
        handle.enqueue("region-free", completed(PluginValue.nullValue()));
        RawMemoryCapability raw = RawMemory.open(handle);
        OwnedMemoryRegion first = raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);
        assertEquals(16, first.facts().length());
        PluginException failure = assertThrows(PluginException.class,
                () -> raw.allocate(new RawAddressSpaceId("kernel"), 16, 8));
        assertEquals(PluginFailureCode.UNKNOWN_EFFECT, failure.code());
        assertEquals(1, handle.invocations.getOrDefault("region-free", 0).intValue());
        assertEquals(1, handle.closeCount);
        assertThrows(IllegalStateException.class, first::facts);
        failure = assertThrows(PluginException.class, raw::addressSpaces);
        assertEquals(PluginFailureCode.NOT_READY, failure.code());
        raw.close();
        assertEquals(1, handle.closeCount);
    }

    @Test
    public void regionFreeUnknownIsTerminalAndNeverRetried() throws Exception {
        FakeHandle handle = readyHandle();
        handle.enqueue("allocate", completed(PluginValue.ofObject(Map.of(
                "regionToken", PluginValue.ofString("region-1"),
                "facts", regionFacts("kernel", 0x2000, 16)))));
        handle.enqueue("region-free", unknown(PluginValue.nullValue()));
        RawMemoryCapability raw = RawMemory.open(handle);
        OwnedMemoryRegion region = raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);
        PluginException failure = assertThrows(PluginException.class, region::free);
        assertEquals(PluginFailureCode.UNKNOWN_EFFECT, failure.code());
        PluginException childClose = assertThrows(PluginException.class, region::close);
        assertCleanupPreserves(childClose, PluginFailureCode.UNKNOWN_EFFECT);
        PluginException parentClose = assertThrows(PluginException.class, raw::close);
        assertCleanupPreserves(parentClose, PluginFailureCode.UNKNOWN_EFFECT);
        assertEquals(1, handle.invocations.getOrDefault("region-free", 0).intValue());
        assertEquals(1, handle.closeCount);
        raw.close();
        assertEquals(1, handle.invocations.getOrDefault("region-free", 0).intValue());
        assertEquals(1, handle.closeCount);
    }

    @Test
    public void regionFreeCancellationRemainsVisibleAtParentClose() throws Exception {
        FakeHandle handle = readyHandle();
        handle.enqueue("allocate", completed(allocation("region-1", 0x2000)));
        handle.enqueue("region-free", new CapabilityResult(
                CapabilityCompletion.CANCELLED, PluginValue.nullValue(),
                "cancelled", Optional.empty()));
        RawMemoryCapability raw = RawMemory.open(handle);
        OwnedMemoryRegion region = raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);
        PluginException failure = assertThrows(PluginException.class, region::free);
        assertEquals(PluginFailureCode.CANCELLED, failure.code());
        PluginException parentClose = assertThrows(PluginException.class, raw::close);
        assertCleanupPreserves(parentClose, PluginFailureCode.CANCELLED);
        assertEquals(1, handle.invocations.getOrDefault("region-free", 0).intValue());
        raw.close();
    }

    @Test
    public void malformedResponseTaintsSessionAndNeverLeaksRuntimeFailure() throws Exception {
        FakeHandle handle = readyHandle();
        handle.enqueue("read", completed(transfer(3, 3, new byte[] {1, 2, 3}, false,
                RawErrorCategory.NONE, EffectCertainty.NONE)));
        RawMemoryCapability firstRaw = RawMemory.open(handle);
        PluginException failure = assertThrows(PluginException.class,
                () -> firstRaw.read(new RawAddressSpaceId("kernel"), new UnsignedAddress(64, 0x1000), 4));
        assertEquals(PluginFailureCode.CONTRACT_FAILURE, failure.code());
        failure = assertThrows(PluginException.class,
                () -> firstRaw.read(new RawAddressSpaceId("kernel"), new UnsignedAddress(64, 0x1000), 4));
        assertEquals(PluginFailureCode.NOT_READY, failure.code());
        firstRaw.close();
        assertEquals(1, handle.closeCount);

        FakeHandle malformed = new FakeHandle(descriptor("ghostlock.raw-memory", operations()));
        PluginValue malformedSpace = PluginValue.ofObject(Map.of(
                        "id", PluginValue.ofString("kernel"),
                        "targetIdentity", PluginValue.ofString("device/kernel"),
                        "addressWidth", PluginValue.ofSigned(64),
                        "byteOrder", PluginValue.ofString("MIDDLE_ENDIAN"),
                        "minimumAlignment", PluginValue.ofUnsigned(8),
                        "maxTransfer", PluginValue.ofUnsigned(4096),
                        "readable", PluginValue.ofBoolean(true),
                        "writable", PluginValue.ofBoolean(true),
                        "allocatable", PluginValue.ofBoolean(true),
                        "externalAbsoluteAddress", PluginValue.ofBoolean(true)));
        malformed.enqueue("address-spaces",
                completed(PluginValue.ofList(List.of(malformedSpace))));
        RawMemoryCapability malformedRaw = RawMemory.open(malformed);
        failure = assertThrows(PluginException.class, malformedRaw::addressSpaces);
        assertEquals(PluginFailureCode.CONTRACT_FAILURE, failure.code());
        malformedRaw.close();
    }

    @Test
    public void parentCloseFreesOwnedRegionsInReverseOrderAndIsIdempotent() throws Exception {
        FakeHandle handle = readyHandle();
        handle.enqueue("allocate", completed(allocation("region-1", 0x2000)));
        handle.enqueue("allocate", completed(allocation("region-2", 0x3000)));
        handle.enqueue("region-free", completed(PluginValue.nullValue()));
        handle.enqueue("region-free", completed(PluginValue.nullValue()));
        RawMemoryCapability raw = RawMemory.open(handle);
        raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);
        raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);
        raw.close();
        assertEquals(List.of("region-2", "region-1"), handle.freedRegionTokens);
        assertEquals(1, handle.closeCount);
        raw.close();
        assertEquals(2, handle.freedRegionTokens.size());
        assertEquals(1, handle.closeCount);
    }

    @Test
    public void parentCloseContinuesAfterChildFailureAndFreezesTerminalState() throws Exception {
        FakeHandle handle = readyHandle();
        handle.enqueue("allocate", completed(allocation("region-1", 0x2000)));
        handle.enqueue("allocate", completed(allocation("region-2", 0x3000)));
        handle.enqueue("region-free", new CapabilityResult(
                CapabilityCompletion.FAILED, PluginValue.nullValue(), "failed", Optional.empty()));
        handle.enqueue("region-free", completed(PluginValue.nullValue()));
        RawMemoryCapability raw = RawMemory.open(handle);
        OwnedMemoryRegion first = raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);
        OwnedMemoryRegion second = raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);
        PluginException failure = assertThrows(PluginException.class, raw::close);
        assertEquals(PluginFailureCode.CLEANUP_FAILURE, failure.code());
        assertEquals(List.of("region-2", "region-1"), handle.freedRegionTokens);
        assertEquals(1, handle.closeCount);
        assertThrows(IllegalStateException.class, first::facts);
        assertThrows(IllegalStateException.class, second::facts);
        raw.close();
        assertEquals(2, handle.freedRegionTokens.size());
        assertEquals(1, handle.closeCount);
    }

    @Test
    public void priorChildCloseFailureIsAggregatedWhileOtherChildrenStillClose() throws Exception {
        FakeHandle handle = readyHandle();
        handle.enqueue("allocate", completed(allocation("region-1", 0x2000)));
        handle.enqueue("allocate", completed(allocation("region-2", 0x3000)));
        handle.enqueue("region-free", new CapabilityResult(
                CapabilityCompletion.FAILED, PluginValue.nullValue(),
                "failed", Optional.empty()));
        handle.enqueue("region-free", completed(PluginValue.nullValue()));
        RawMemoryCapability raw = RawMemory.open(handle);
        OwnedMemoryRegion first = raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);
        OwnedMemoryRegion second = raw.allocate(new RawAddressSpaceId("kernel"), 16, 8);

        PluginException childClose = assertThrows(PluginException.class, second::close);
        assertCleanupPreserves(childClose, PluginFailureCode.IO_FAILURE);
        PluginException parentClose = assertThrows(PluginException.class, raw::close);
        assertCleanupPreserves(parentClose, PluginFailureCode.IO_FAILURE);
        assertEquals(List.of("region-2", "region-1"), handle.freedRegionTokens);
        assertEquals(1, handle.closeCount);
        assertThrows(IllegalStateException.class, first::facts);
        assertThrows(IllegalStateException.class, second::facts);
        raw.close();
        assertEquals(2, handle.freedRegionTokens.size());
        assertEquals(1, handle.closeCount);
    }

    private static FakeHandle readyHandle() {
        FakeHandle handle = new FakeHandle(descriptor("ghostlock.raw-memory", operations()));
        PluginValue space = PluginValue.ofObject(Map.of(
                        "id", PluginValue.ofString("kernel"),
                        "targetIdentity", PluginValue.ofString("device/kernel"),
                        "addressWidth", PluginValue.ofSigned(64),
                        "byteOrder", PluginValue.ofString("LITTLE_ENDIAN"),
                        "minimumAlignment", PluginValue.ofUnsigned(8),
                        "maxTransfer", PluginValue.ofUnsigned(4096),
                        "readable", PluginValue.ofBoolean(true),
                        "writable", PluginValue.ofBoolean(true),
                        "allocatable", PluginValue.ofBoolean(true),
                        "externalAbsoluteAddress", PluginValue.ofBoolean(true)));
        handle.enqueue("address-spaces", completed(PluginValue.ofList(List.of(space))));
        return handle;
    }

    private static PluginValue transfer(
            int requested, int transferred, byte[] bytes, boolean partial,
            RawErrorCategory error, EffectCertainty effect) {
        return PluginValue.ofObject(Map.of(
                "requested", PluginValue.ofUnsigned(requested),
                "transferred", PluginValue.ofUnsigned(transferred),
                "bytes", PluginValue.ofBytes(bytes),
                "partial", PluginValue.ofBoolean(partial),
                "error", PluginValue.ofString(error.name()),
                "nativeStatus", PluginValue.nullValue(),
                "effect", PluginValue.ofString(effect.name())));
    }

    private static PluginValue regionFacts(String space, long base, long length) {
        return PluginValue.ofObject(Map.of(
                "space", PluginValue.ofString(space),
                "base", PluginValue.ofUnsigned(base),
                "length", PluginValue.ofUnsigned(length),
                "owned", PluginValue.ofBoolean(true),
                "readable", PluginValue.ofBoolean(true),
                "writable", PluginValue.ofBoolean(true)));
    }

    private static PluginValue allocation(String token, long base) {
        return PluginValue.ofObject(Map.of(
                "regionToken", PluginValue.ofString(token),
                "facts", regionFacts("kernel", base, 16)));
    }

    private static CapabilityResult completed(PluginValue value) {
        return new CapabilityResult(CapabilityCompletion.COMPLETED, value, "ok", Optional.empty());
    }

    private static CapabilityResult unknown(PluginValue value) {
        return new CapabilityResult(CapabilityCompletion.UNKNOWN, value, "unknown", Optional.empty());
    }

    private static void assertCleanupPreserves(
            PluginException cleanup, PluginFailureCode originalCode) {
        assertEquals(PluginFailureCode.CLEANUP_FAILURE, cleanup.code());
        assertEquals(1, cleanup.getSuppressed().length);
        PluginException original = (PluginException) cleanup.getSuppressed()[0];
        assertEquals(originalCode, original.code());
    }

    private static PluginCapabilityDescriptor descriptor(
            String contractId, List<CapabilityOperationDescriptor> operations) {
        TargetVariant target = new TargetVariant(
                PluginPlatform.ANDROID, PluginArchitecture.ARM64, "arm64-v8a", "release", 28, false);
        ExactComponentRef component = new ExactComponentRef(
                new ExactPackageRef(new PackageReleaseRef(new StablePackageRef("publisher", "package"), 1),
                        target, new Sha256("00".repeat(32))),
                "backend", PluginComponentKind.BACKEND);
        return new PluginCapabilityDescriptor(
                new ExactExportRef(component, "memory", contractId, new ContractVersion(1, 0)),
                Set.of(CapabilityVisibility.CUSTOM_CALLABLE), operations);
    }

    private static List<CapabilityOperationDescriptor> operations() {
        return List.of("address-spaces", "read", "write", "allocate", "query",
                        "region-read", "region-write", "region-free").stream()
                .map(id -> new CapabilityOperationDescriptor(
                        id,
                        "ghostlock.raw-memory." + id + ".request/v1",
                        "ghostlock.raw-memory." + id + ".response/v1"))
                .toList();
    }

    private static final class FakeHandle implements PluginCapabilityHandle {
        private final PluginCapabilityDescriptor descriptor;
        private final Map<String, Deque<CapabilityResult>> results = new LinkedHashMap<>();
        private final Map<String, Integer> invocations = new LinkedHashMap<>();
        private final List<String> freedRegionTokens = new ArrayList<>();
        private int closeCount;

        private FakeHandle(PluginCapabilityDescriptor descriptor) {
            this.descriptor = descriptor;
        }

        private void enqueue(String operation, CapabilityResult result) {
            results.computeIfAbsent(operation, ignored -> new ArrayDeque<>()).add(result);
        }

        @Override public PluginCapabilityDescriptor descriptor() { return descriptor; }

        @Override
        public CapabilityResult invoke(String operationId, PluginValue request) throws PluginException {
            invocations.merge(operationId, 1, Integer::sum);
            if (operationId.equals("region-free")) {
                freedRegionTokens.add(request.objectValue().get("regionToken").stringValue());
            }
            Deque<CapabilityResult> queue = results.get(operationId);
            if (queue == null || queue.isEmpty()) {
                throw new PluginException(PluginFailureCode.CONTRACT_FAILURE,
                        "unexpected fake invocation");
            }
            return queue.removeFirst();
        }

        @Override public void requestStop() {}
        @Override public void close() { closeCount++; }
    }
}
