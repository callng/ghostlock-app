package com.ghostlock.plugin.api.v2;

public record DeclaredArtifactOutput(
        String outputId,
        String artifactKind,
        TargetVariant target) implements DeclaredOutputRef {
    public DeclaredArtifactOutput {
        outputId = ApiValidation.stableCode(outputId, "outputId");
        artifactKind = ApiValidation.stableCode(artifactKind, "artifactKind");
        target = ApiValidation.nonNull(target, "target");
    }

    @Override
    public OutputKind kind() {
        return OutputKind.ARTIFACT;
    }
}
