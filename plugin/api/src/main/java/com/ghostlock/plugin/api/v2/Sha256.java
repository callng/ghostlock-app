package com.ghostlock.plugin.api.v2;

public record Sha256(String value) {
    public Sha256 {
        value = ApiValidation.sha256(value);
    }
}
