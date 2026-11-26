package com.ghostlock.plugin.api.v2;

public record UnsignedAddress(int width, long bits) {
    public UnsignedAddress {
        if (width != 32 && width != 64) throw new IllegalArgumentException("width must be 32 or 64");
        if (width == 32 && (bits & 0xffffffff00000000L) != 0) {
            throw new IllegalArgumentException("address does not fit 32 bits");
        }
    }
}
