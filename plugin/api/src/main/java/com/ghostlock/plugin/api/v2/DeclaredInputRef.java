package com.ghostlock.plugin.api.v2;

public sealed interface DeclaredInputRef permits DeclaredDocumentInput, DeclaredArtifactInput {
    String inputId();
    OutputKind kind();
}
