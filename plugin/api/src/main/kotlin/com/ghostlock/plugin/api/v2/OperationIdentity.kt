package com.ghostlock.plugin.api.v2

data class OperationSurfaceId(
    val pluginId: String,
    val localId: String,
) {
    init {
        ApiValidation.manifestId(pluginId, "pluginId")
        ApiValidation.manifestId(localId, "localId")
    }
}

data class OperationId(
    val localId: String,
) {
    init {
        ApiValidation.manifestId(localId, "localId")
    }
}

data class OperationRef(
    val surfaceId: OperationSurfaceId,
    val operationId: OperationId,
)

data class PluginTypeId(
    val pluginId: String,
    val moduleId: String,
    val className: String,
) {
    init {
        ApiValidation.manifestId(pluginId, "pluginId")
        ApiValidation.manifestId(moduleId, "moduleId")
        ApiValidation.jvmClassName(className, "className")
    }
}

enum class ExecutionDomain {
    APP,
    SHIZUKU_SHELL,
    DESKTOP_CHILD,
}
