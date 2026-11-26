package com.ghostlock.plugin.api.v2;

import java.util.Map;

public record PluginMessageRef(
        String namespace,
        String key,
        Map<String, PluginValue> arguments) {
    public PluginMessageRef {
        namespace = ApiValidation.stableCode(namespace, "namespace");
        key = ApiValidation.stableCode(key, "key");
        arguments = ApiValidation.map(arguments, "arguments");
        arguments.forEach((name, value) -> {
            ApiValidation.stableCode(name, "argument name");
            if (value.tag() != PluginValue.Tag.NULL
                    && value.tag() != PluginValue.Tag.BOOLEAN
                    && value.tag() != PluginValue.Tag.SIGNED
                    && value.tag() != PluginValue.Tag.UNSIGNED
                    && value.tag() != PluginValue.Tag.DECIMAL
                    && value.tag() != PluginValue.Tag.STRING
                    && value.tag() != PluginValue.Tag.BYTES) {
                throw new IllegalArgumentException("message arguments must be scalar values");
            }
        });
    }
}
