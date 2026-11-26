package com.ghostlock.plugin.api.v2;

public record RawRegionFacts(
        RawAddressSpaceId space,
        UnsignedAddress base,
        long length,
        boolean owned,
        boolean readable,
        boolean writable) {
    public RawRegionFacts {
        space = ApiValidation.nonNull(space, "space");
        base = ApiValidation.nonNull(base, "base");
        if (length < 0) throw new IllegalArgumentException("length must be nonnegative");
    }
}
