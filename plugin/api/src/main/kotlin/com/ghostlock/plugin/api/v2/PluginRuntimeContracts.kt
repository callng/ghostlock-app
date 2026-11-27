package com.ghostlock.plugin.api.v2

import java.nio.file.Path
import kotlinx.coroutines.flow.StateFlow

data class PluginRuntimeTarget(
    val platform: PluginPlatform,
    val architecture: PluginArchitecture,
    val minimumPlatformVersion: Int?,
) {
    init {
        require(minimumPlatformVersion == null || minimumPlatformVersion >= 0) {
            "minimumPlatformVersion must not be negative"
        }
    }
}

data class PluginIdentity(
    val id: String,
    val versionCode: Long,
    val target: PluginRuntimeTarget,
    val semanticContentRoot: String,
) {
    init {
        ApiValidation.manifestId(id, "plugin id")
        require(versionCode >= 0) { "versionCode must not be negative" }
        ApiValidation.sha256(semanticContentRoot)
    }
}

data class ModuleIdentity(
    val plugin: PluginIdentity,
    val id: String,
) {
    init {
        ApiValidation.manifestId(id, "module id")
    }
}

class ExtensionPointName<T : Any>(
    val name: String,
    val type: Class<T>,
) {
    init {
        ApiValidation.manifestId(name, "extension point name")
    }
}

interface ExtensionArea {
    fun <T : Any> extensions(point: ExtensionPointName<T>): List<T>
}

enum class ServiceScope {
    HOST,
    PLUGIN,
    UI_SESSION,
    PREPARATION_SESSION,
    RUN_SESSION,
}

class ServiceKey<T : Any>(
    val type: Class<T>,
)

interface ServiceContainer {
    fun <T : Any> service(key: ServiceKey<T>): T
}

interface PluginPaths {
    fun nativeLibrary(logicalName: String): Path
}

interface PluginMessages {
    val locale: StateFlow<String>

    fun message(key: String, arguments: Map<String, PluginValue> = emptyMap()): String
}

interface PluginContext {
    val plugin: PluginIdentity
    val module: ModuleIdentity
    val extensions: ExtensionArea
    val services: ServiceContainer
    val paths: PluginPaths
    val messages: PluginMessages
    val logs: PluginLogSink
}

data class StateIssue(
    val code: String,
    val message: String,
) {
    init {
        ApiValidation.stableCode(code, "state issue code")
        require(message.isNotBlank()) { "state issue message must not be blank" }
    }
}

interface PluginStateComponent<T : Any> {
    val state: StateFlow<T>

    fun getState(): T

    fun validate(state: T): List<StateIssue>

    fun loadState(state: T)
}

enum class PluginFailurePhase {
    LOAD_CLASS,
    VALIDATE,
    CONSTRUCT,
    RESTORE_STATE,
    PERSIST_STATE,
    CLOSE,
}

class PluginFailure(
    val plugin: PluginIdentity,
    val module: ModuleIdentity,
    val subject: String,
    val phase: PluginFailurePhase,
    val detail: String,
    cause: Throwable? = null,
) : RuntimeException(detail, cause) {
    init {
        require(module.plugin == plugin) { "module must belong to plugin" }
        ApiValidation.stableCode(subject, "failure subject")
        require(detail.isNotBlank()) { "failure detail must not be blank" }
    }
}
