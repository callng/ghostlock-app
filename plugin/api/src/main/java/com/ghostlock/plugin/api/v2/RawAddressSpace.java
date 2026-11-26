package com.ghostlock.plugin.api.v2;

public record RawAddressSpace(
        RawAddressSpaceId id,
        String targetIdentity,
        int addressWidth,
        ByteOrder byteOrder,
        long minimumAlignment,
        int maxTransfer,
        boolean readable,
        boolean writable,
        boolean allocatable,
        boolean externalAbsoluteAddress) {
    public RawAddressSpace {
        id = ApiValidation.nonNull(id, "id");
        targetIdentity = ApiValidation.text(targetIdentity, "targetIdentity");
        if (addressWidth != 32 && addressWidth != 64) {
            throw new IllegalArgumentException("addressWidth must be 32 or 64");
        }
        byteOrder = ApiValidation.nonNull(byteOrder, "byteOrder");
        if (minimumAlignment < 1 || (minimumAlignment & (minimumAlignment - 1)) != 0) {
            throw new IllegalArgumentException("minimumAlignment must be a positive power of two");
        }
        if (maxTransfer < 1) throw new IllegalArgumentException("maxTransfer must be positive");
    }
}
