package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.core.v2.AdmittedPluginPackageV2
import com.ghostlock.plugin.core.v2.ArchitectureModel
import com.ghostlock.plugin.core.v2.PlatformModel
import com.ghostlock.plugin.core.v2.PluginMetadataCodecV2
import com.ghostlock.plugin.core.v2.TargetModel
import java.nio.file.Path

data class HostCompatibility(
    val platform: PlatformModel,
    val architecture: ArchitectureModel,
    val platformVersion: Int?,
    val hostApiMajor: Int,
    val hostApiMinor: Int,
) {
    fun accepts(target: TargetModel): Boolean {
        val platformMatches = target.platform == PlatformModel.UNIVERSAL || target.platform == platform
        val architectureMatches =
            target.architecture == ArchitectureModel.UNIVERSAL || target.architecture == architecture
        val versionMatches = target.minimumPlatformVersion?.let { minimum ->
            platformVersion != null && platformVersion >= minimum
        } ?: true
        return platformMatches && architectureMatches && versionMatches
    }

    fun accepts(plugin: AdmittedPluginPackageV2): Boolean {
        val range = plugin.manifest.hostApi
        val maximumMinor = range.maxMinor
        return accepts(plugin.manifest.target) &&
            range.major == hostApiMajor &&
            hostApiMinor >= range.minMinor &&
            (maximumMinor == null || hostApiMinor <= maximumMinor)
    }
}

data class PluginPackageIdentity(
    val pluginId: String,
    val versionCode: Long,
    val target: TargetModel,
    val semanticContentRoot: String,
) {
    init {
        PluginMetadataCodecV2.requireIdentifier(pluginId)
        require(versionCode > 0) { "versionCode must be positive" }
        require(semanticContentRoot.matches(LOWER_SHA256)) { "invalid semantic content root" }
    }

    val directoryName: String
        get() = buildString {
            append(versionCode)
            append('-')
            append(target.platform.name.lowercase())
            append('-')
            append(target.architecture.name.lowercase())
            target.minimumPlatformVersion?.let {
                append('-')
                append(it)
            }
        }

    companion object {
        fun from(plugin: AdmittedPluginPackageV2): PluginPackageIdentity {
            val exact = PluginMetadataCodecV2.exactPackageObject(plugin.manifest)
            return PluginPackageIdentity(
                pluginId = exact.plugin.id,
                versionCode = exact.plugin.versionCode,
                target = exact.target,
                semanticContentRoot = exact.semanticContentRoot,
            )
        }
    }
}

data class InstalledPluginPackage(
    val identity: PluginPackageIdentity,
    val directory: Path,
    val admitted: AdmittedPluginPackageV2,
)

data class InvalidInstalledPackage(
    val directory: Path,
    val reason: String,
)

data class InstalledInventory(
    val packages: List<InstalledPluginPackage>,
    val invalid: List<InvalidInstalledPackage>,
) {
    private val byIdentity = packages.associateBy(InstalledPluginPackage::identity)

    fun find(identity: PluginPackageIdentity): InstalledPluginPackage? = byIdentity[identity]
}

enum class PluginSelectionSource { BUNDLED, EXTERNAL }

data class PluginSelection(
    val pluginId: String,
    val selected: PluginPackageIdentity?,
    val lastKnownGood: PluginPackageIdentity?,
    val source: PluginSelectionSource,
) {
    init {
        PluginMetadataCodecV2.requireIdentifier(pluginId)
        require(selected == null || selected.pluginId == pluginId)
        require(lastKnownGood == null || lastKnownGood.pluginId == pluginId)
    }
}

data class SelectionSnapshot(
    val selections: Map<String, PluginSelection>,
    val corruptPluginIds: Set<String>,
)

sealed interface DisabledPluginsSnapshot {
    data class Available(val pluginIds: Set<String>) : DisabledPluginsSnapshot
    data class FailSafe(val reason: String) : DisabledPluginsSnapshot
}

private val LOWER_SHA256 = Regex("[0-9a-f]{64}")
