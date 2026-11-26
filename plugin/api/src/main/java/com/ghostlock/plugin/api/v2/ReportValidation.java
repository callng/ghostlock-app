package com.ghostlock.plugin.api.v2;

final class ReportValidation {
    private ReportValidation() {}

    static void requireLegal(DomainCompletion completion, ExternalEffectState effect) {
        boolean valid = switch (completion) {
            case COMPLETED -> effect == ExternalEffectState.NONE
                    || effect == ExternalEffectState.APPLIED
                    || effect == ExternalEffectState.CLEANED
                    || effect == ExternalEffectState.HELD;
            case REFUSED -> effect == ExternalEffectState.NONE;
            case FAILED, CANCELLED -> effect == ExternalEffectState.NONE
                    || effect == ExternalEffectState.CLEANED
                    || effect == ExternalEffectState.HELD
                    || effect == ExternalEffectState.UNKNOWN;
            case UNKNOWN -> effect == ExternalEffectState.HELD
                    || effect == ExternalEffectState.UNKNOWN;
        };
        if (!valid) throw new IllegalArgumentException("illegal completion/effect pair");
    }
}
