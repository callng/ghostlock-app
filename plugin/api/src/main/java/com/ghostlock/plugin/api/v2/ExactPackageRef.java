package com.ghostlock.plugin.api.v2;

public record ExactPackageRef(
        PackageReleaseRef release,
        TargetVariant target,
        Sha256 semanticContentRoot) {
    public ExactPackageRef {
        release = ApiValidation.nonNull(release, "release");
        target = ApiValidation.nonNull(target, "target");
        semanticContentRoot = ApiValidation.nonNull(semanticContentRoot, "semanticContentRoot");
    }
}
