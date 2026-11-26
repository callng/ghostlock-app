package com.ghostlock.plugin.api.v2;

public record DeclaredArtifactInput(
        String inputId,
        String artifactKind,
        TargetVariant target) implements DeclaredInputRef {
    public DeclaredArtifactInput {
        inputId = ApiValidation.stableCode(inputId, "inputId");
        artifactKind = ApiValidation.stableCode(artifactKind, "artifactKind");
        target = ApiValidation.nonNull(target, "target");
    }

    @Override
    public OutputKind kind() {
        return OutputKind.ARTIFACT;
    }
}
