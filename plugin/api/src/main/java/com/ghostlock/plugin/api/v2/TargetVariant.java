package com.ghostlock.plugin.api.v2;

public record TargetVariant(
        PluginPlatform platform,
        PluginArchitecture architecture,
        String abi,
        String variant,
        int minimumPlatformVersion,
        boolean dataOnly) {
    public TargetVariant {
        platform = ApiValidation.nonNull(platform, "platform");
        architecture = ApiValidation.nonNull(architecture, "architecture");
        abi = ApiValidation.stableCode(abi, "abi");
        variant = ApiValidation.stableCode(variant, "variant");
        if (minimumPlatformVersion < 0) {
            throw new IllegalArgumentException("minimumPlatformVersion must be nonnegative");
        }
        if ((platform == PluginPlatform.UNIVERSAL || architecture == PluginArchitecture.UNIVERSAL)
                && (!dataOnly || platform != PluginPlatform.UNIVERSAL
                || architecture != PluginArchitecture.UNIVERSAL)) {
            throw new IllegalArgumentException("UNIVERSAL target must be data-only and fully universal");
        }
    }
}
