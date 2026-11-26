package com.ghostlock.plugin.api.v2;

public final class PluginException extends Exception {
    private final PluginFailureCode code;
    private final String technicalDetail;

    public PluginException(PluginFailureCode code, String technicalDetail) {
        super(ApiValidation.technicalDetail(technicalDetail));
        this.code = ApiValidation.nonNull(code, "code");
        this.technicalDetail = technicalDetail;
    }

    public PluginFailureCode code() {
        return code;
    }

    public String technicalDetail() {
        return technicalDetail;
    }
}
