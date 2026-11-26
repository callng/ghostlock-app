package com.ghostlock.plugin.api.v2;

public sealed interface DeclaredOutputRef permits DeclaredDocumentOutput, DeclaredArtifactOutput {
    String outputId();
    OutputKind kind();
}
