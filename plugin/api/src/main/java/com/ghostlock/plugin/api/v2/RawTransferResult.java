package com.ghostlock.plugin.api.v2;

import java.util.OptionalLong;

public record RawTransferResult(
        int requested,
        int transferred,
        byte[] bytes,
        boolean partial,
        RawErrorCategory error,
        OptionalLong nativeStatus,
        EffectCertainty effect) {
    public RawTransferResult {
        bytes = ApiValidation.nonNull(bytes, "bytes").clone();
        error = ApiValidation.nonNull(error, "error");
        nativeStatus = ApiValidation.nonNull(nativeStatus, "nativeStatus");
        effect = ApiValidation.nonNull(effect, "effect");
        if (requested < 0 || transferred < 0 || transferred > requested) {
            throw new IllegalArgumentException("invalid transfer counts");
        }
        if (bytes.length != 0 && bytes.length != transferred) {
            throw new IllegalArgumentException("read bytes must equal transferred count");
        }
        if (partial != (transferred < requested)) {
            throw new IllegalArgumentException("partial must match transfer counts");
        }
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }
}
