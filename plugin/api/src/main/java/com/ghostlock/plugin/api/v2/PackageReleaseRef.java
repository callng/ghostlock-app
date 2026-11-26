package com.ghostlock.plugin.api.v2;

public record PackageReleaseRef(StablePackageRef stablePackage, long versionCode) {
    public PackageReleaseRef {
        stablePackage = ApiValidation.nonNull(stablePackage, "stablePackage");
        if (versionCode < 1) {
            throw new IllegalArgumentException("versionCode must be positive");
        }
    }
}
