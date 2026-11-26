package com.ghostlock.plugin.api.v2;

public record ContractVersionRange(int major, int minMinor, int maxMinor) {
    public ContractVersionRange {
        if (major < 1 || minMinor < 0 || maxMinor < minMinor) {
            throw new IllegalArgumentException("invalid contract version range");
        }
    }
}
