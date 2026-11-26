package com.ghostlock.plugin.api.v2;

import java.io.IOException;

public final class PluginOutputIOException extends IOException {
    private final String technicalDetail;

    public PluginOutputIOException(String technicalDetail, Throwable cause) {
        super(ApiValidation.technicalDetail(technicalDetail), ApiValidation.nonNull(cause, "cause"));
        this.technicalDetail = technicalDetail;
    }

    public PluginFailureCode code() {
        return PluginFailureCode.CLEANUP_FAILURE;
    }

    String technicalDetail() {
        return technicalDetail;
    }
}
