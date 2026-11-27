package com.ghostlock.plugin.api.v2

enum class BuiltinOperationType {
    UNIT,
    BOOLEAN,
    INT8,
    INT16,
    INT32,
    INT64,
    UINT8,
    UINT16,
    UINT32,
    UINT64,
    FLOAT32,
    FLOAT64,
    DECIMAL,
    STRING,
    BYTES,
}

sealed interface OperationType {
    val nullable: Boolean

    data class Builtin(
        val kind: BuiltinOperationType,
        override val nullable: Boolean,
    ) : OperationType

    data class ListType(
        val element: OperationType,
        override val nullable: Boolean,
    ) : OperationType

    data class StringMapType(
        val value: OperationType,
        override val nullable: Boolean,
    ) : OperationType

    data class PluginDto(
        val id: PluginTypeId,
        override val nullable: Boolean,
    ) : OperationType

    data class ConfigurationRefType(
        val valueType: PluginTypeId,
        override val nullable: Boolean,
    ) : OperationType

    data class ArtifactRefType(
        override val nullable: Boolean,
    ) : OperationType
}
