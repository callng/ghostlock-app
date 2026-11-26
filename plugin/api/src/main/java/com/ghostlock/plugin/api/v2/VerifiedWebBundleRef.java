package com.ghostlock.plugin.api.v2;

public record VerifiedWebBundleRef(
        PluginArtifactHandle artifact,
        String entryPath,
        Sha256 sha256) {
    public VerifiedWebBundleRef {
        artifact = ApiValidation.nonNull(artifact, "artifact");
        entryPath = ApiValidation.normalizedRelativePath(entryPath, "entryPath");
        sha256 = ApiValidation.nonNull(sha256, "sha256");
        PluginArtifactDescriptor descriptor = ApiValidation.nonNull(
                artifact.descriptor(), "artifact descriptor");
        if (!sha256.equals(descriptor.contentSha256())) {
            throw new IllegalArgumentException("sha256 must match artifact content digest");
        }
    }
}
