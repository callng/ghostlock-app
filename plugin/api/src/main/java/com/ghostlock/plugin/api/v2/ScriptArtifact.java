package com.ghostlock.plugin.api.v2;

import java.util.Optional;

public record ScriptArtifact(
        String languageId,
        PluginArtifactHandle source,
        ExactComponentRef customExecutor,
        Optional<VerifiedWebBundleRef> verifiedWebBundle) {
    public ScriptArtifact {
        languageId = ApiValidation.stableCode(languageId, "languageId");
        source = ApiValidation.nonNull(source, "source");
        customExecutor = ApiValidation.nonNull(customExecutor, "customExecutor");
        verifiedWebBundle = ApiValidation.optional(verifiedWebBundle, "verifiedWebBundle");
        if (customExecutor.kind() != PluginComponentKind.CUSTOM_EXECUTOR) {
            throw new IllegalArgumentException("customExecutor must identify a CUSTOM_EXECUTOR component");
        }
    }
}
