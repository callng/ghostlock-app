package com.ghostlock.plugin.api.v2;

public record ContractVersion(int major, int minor) {
    public ContractVersion {
        if (major < 1 || minor < 0) {
            throw new IllegalArgumentException("invalid contract version");
        }
    }
}
