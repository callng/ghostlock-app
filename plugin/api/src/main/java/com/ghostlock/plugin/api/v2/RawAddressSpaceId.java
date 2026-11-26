package com.ghostlock.plugin.api.v2;

public record RawAddressSpaceId(String value) {
    public RawAddressSpaceId {
        value = ApiValidation.stableCode(value, "value");
    }
}
