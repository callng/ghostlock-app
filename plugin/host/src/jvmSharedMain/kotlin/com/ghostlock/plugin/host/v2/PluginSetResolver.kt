package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.core.v2.DependencyModel
import com.ghostlock.plugin.core.v2.ModuleLoadingModel
import com.ghostlock.plugin.core.v2.ModuleModel
import java.nio.file.Path
import java.util.Collections
import java.util.PriorityQueue

data class LoadedPluginModule(
    val plugin: InstalledPluginPackage,
    val module: ModuleModel,
)

class LoadedPlugin(
    val installed: InstalledPluginPackage,
    modules: List<ModuleModel>,
) {
    val modules: List<ModuleModel> = Collections.unmodifiableList(modules.toList())
}

class PluginSet internal constructor(
    plugins: List<LoadedPlugin>,
    moduleOrder: List<LoadedPluginModule>,
    reverseDependents: Map<String, Set<String>>,
    private val retainedDirectories: RetainedInstalledDirectories,
) : AutoCloseable {
    val plugins: List<LoadedPlugin> = Collections.unmodifiableList(plugins.toList())
    val moduleOrder: List<LoadedPluginModule> = Collections.unmodifiableList(moduleOrder.toList())
    val reverseDependents: Map<String, Set<String>> = Collections.unmodifiableMap(
        reverseDependents.mapValues { Collections.unmodifiableSet(it.value.toSet()) },
    )
    val installedDirectories: List<Path> get() = retainedDirectories.directories

    internal fun retainInstalledDirectories(directories: Collection<Path>): RetainedInstalledDirectories =
        retainedDirectories.retainAgain(directories)

    override fun close() = retainedDirectories.close()
}

class PluginSetBuildResult(
    val pluginSet: PluginSet,
    unavailable: Map<String, String>,
    installedButUnselected: Set<String>,
    corruptSelections: Set<String>,
    val minimalHostReason: String?,
) {
    val unavailable: Map<String, String> = Collections.unmodifiableMap(unavailable.toMap())
    val installedButUnselected: Set<String> = Collections.unmodifiableSet(installedButUnselected.toSet())
    val corruptSelections: Set<String> = Collections.unmodifiableSet(corruptSelections.toSet())
}

class PluginSetResolver(
    private val compatibility: HostCompatibility,
    private val retention: InstalledDirectoryRetention,
) {
    fun build(
        inventory: InstalledInventory,
        selections: SelectionSnapshot,
        disabled: DisabledPluginsSnapshot,
        forceMinimalHostReason: String? = null,
    ): PluginSetBuildResult {
        val disabledFailure = (disabled as? DisabledPluginsSnapshot.FailSafe)?.reason
        val minimalReason = listOfNotNull(forceMinimalHostReason, disabledFailure).takeIf { it.isNotEmpty() }?.joinToString("; ")
        if (minimalReason != null) {
            return PluginSetBuildResult(
                pluginSet = emptyPluginSet(),
                unavailable = emptyMap(),
                installedButUnselected = inventory.packages.map { it.identity.pluginId }.toSet(),
                corruptSelections = selections.corruptPluginIds,
                minimalHostReason = minimalReason,
            )
        }
        val disabledIds = (disabled as DisabledPluginsSnapshot.Available).pluginIds
        val unavailable = LinkedHashMap<String, String>()
        val selected = LinkedHashMap<String, InstalledPluginPackage>()
        selections.selections.toSortedMap().forEach { (pluginId, selection) ->
            val identity = selection.selected ?: return@forEach
            when {
                pluginId in disabledIds -> unavailable[pluginId] = "plugin is disabled"
                inventory.find(identity) == null -> unavailable[pluginId] = "selected payload is missing or invalid"
                !compatibility.accepts(inventory.find(identity)!!.admitted) ->
                    unavailable[pluginId] = "selected payload is incompatible"
                else -> selected[pluginId] = inventory.find(identity)!!
            }
        }

        val resolver = RequiredClosureResolver(selected, compatibility)
        val closures = LinkedHashMap<String, Set<ModuleKey>>()
        selected.keys.sorted().forEach { pluginId ->
            try {
                closures[pluginId] = resolver.resolvePlugin(pluginId)
            } catch (error: ResolutionFailure) {
                unavailable[pluginId] = error.message ?: "required closure failed"
            }
        }
        var changed: Boolean
        do {
            changed = false
            closures.toMap().forEach { (pluginId, closure) ->
                val failedDependency = closure.firstOrNull { it.pluginId !in closures }
                if (failedDependency != null) {
                    closures.remove(pluginId)
                    unavailable[pluginId] = "required dependency ${failedDependency.pluginId} is unavailable"
                    changed = true
                }
            }
        } while (changed)

        val loadedKeys = closures.values.flatten().toMutableSet()
        val optionalCandidates = closures.keys.flatMap { pluginId ->
            selected.getValue(pluginId).admitted.manifest.modules
                .filter { it.loading == ModuleLoadingModel.OPTIONAL }
                .map { ModuleKey(pluginId, it.id) }
        }.filterNot(loadedKeys::contains).toMutableSet()
        do {
            changed = false
            optionalCandidates.sorted().toList().forEach { key ->
                val module = selected.getValue(key.pluginId).module(key.moduleId)
                val targetCompatible = module.target?.let(compatibility::accepts) ?: true
                if (targetCompatible && module.dependencies.all { dependency ->
                        dependency.resolveAgainst(selected, loadedKeys) != null
                    }
                ) {
                    loadedKeys += key
                    optionalCandidates -= key
                    changed = true
                }
            }
        } while (changed)

        val moduleOrder = topologicalOrder(selected, loadedKeys)
        val pluginOrder = moduleOrder.map { it.plugin.identity.pluginId }.distinct()
        val loadedPlugins = pluginOrder.map { pluginId ->
            val installed = selected.getValue(pluginId)
            LoadedPlugin(
                installed = installed,
                modules = moduleOrder.filter { it.plugin.identity.pluginId == pluginId }.map(LoadedPluginModule::module),
            )
        }
        val reverse = linkedMapOf<String, MutableSet<String>>()
        moduleOrder.forEach { loaded ->
            loaded.module.dependencies.forEach { dependency ->
                if (dependency.pluginId != loaded.plugin.identity.pluginId) {
                    reverse.getOrPut(dependency.pluginId, ::linkedSetOf) += loaded.plugin.identity.pluginId
                }
            }
        }
        val retained = retention.retain(loadedPlugins.map { it.installed.directory })
        val installedIds = inventory.packages.map { it.identity.pluginId }.toSet()
        val activelySelectedIds = selections.selections.values.filter { it.selected != null }.map { it.pluginId }.toSet()
        return PluginSetBuildResult(
            pluginSet = PluginSet(loadedPlugins, moduleOrder, reverse.mapValues { it.value.toSet() }, retained),
            unavailable = unavailable,
            installedButUnselected = installedIds - activelySelectedIds,
            corruptSelections = selections.corruptPluginIds,
            minimalHostReason = null,
        )
    }

    private fun emptyPluginSet(): PluginSet = PluginSet(
        plugins = emptyList(),
        moduleOrder = emptyList(),
        reverseDependents = emptyMap(),
        retainedDirectories = retention.retain(emptyList()),
    )
}

private data class ModuleKey(val pluginId: String, val moduleId: String) : Comparable<ModuleKey> {
    override fun compareTo(other: ModuleKey): Int =
        compareValuesBy(this, other, ModuleKey::pluginId, ModuleKey::moduleId)
}

private class RequiredClosureResolver(
    private val selected: Map<String, InstalledPluginPackage>,
    private val compatibility: HostCompatibility,
) {
    fun resolvePlugin(pluginId: String): Set<ModuleKey> {
        val resolved = linkedSetOf<ModuleKey>()
        val visiting = linkedSetOf<ModuleKey>()
        val packageBases = hashSetOf<String>()

        fun resolve(key: ModuleKey) {
            if (key in resolved) return
            if (!visiting.add(key)) throw ResolutionFailure("required dependency cycle includes $key")
            val installed = selected[key.pluginId]
                ?: throw ResolutionFailure("required plugin ${key.pluginId} is not selected")
            if (packageBases.add(key.pluginId)) {
                installed.admitted.manifest.modules
                    .filter { it.loading == ModuleLoadingModel.REQUIRED && it.id != key.moduleId }
                    .forEach { resolve(ModuleKey(key.pluginId, it.id)) }
            }
            val module = installed.admitted.manifest.modules.singleOrNull { it.id == key.moduleId }
                ?: throw ResolutionFailure("required module ${key.pluginId}/${key.moduleId} is missing")
            if (module.target?.let(compatibility::accepts) == false) {
                throw ResolutionFailure("required module ${key.pluginId}/${key.moduleId} is incompatible")
            }
            module.dependencies.forEach { dependency ->
                val target = dependency.resolveAgainst(selected, null)
                    ?: throw ResolutionFailure("dependency ${dependency.pluginId}/${dependency.moduleId ?: "main"} is missing or out of range")
                resolve(target)
            }
            visiting.remove(key)
            resolved += key
        }

        val installed = selected.getValue(pluginId)
        installed.admitted.manifest.modules
            .filter { it.loading == ModuleLoadingModel.REQUIRED }
            .forEach { resolve(ModuleKey(pluginId, it.id)) }
        return resolved
    }
}

private fun DependencyModel.resolveAgainst(
    selected: Map<String, InstalledPluginPackage>,
    loaded: Set<ModuleKey>?,
): ModuleKey? {
    val plugin = selected[pluginId] ?: return null
    val version = plugin.identity.versionCode
    val maximumVersion = this.version.maxVersionCode
    if (version < this.version.minVersionCode ||
        (maximumVersion != null && version > maximumVersion)
    ) return null
    val targetModule = moduleId ?: plugin.admitted.manifest.main.id
    val key = ModuleKey(pluginId, targetModule)
    if (plugin.admitted.manifest.modules.none { it.id == targetModule }) return null
    if (loaded != null && key !in loaded) return null
    return key
}

private fun topologicalOrder(
    selected: Map<String, InstalledPluginPackage>,
    loaded: Set<ModuleKey>,
): List<LoadedPluginModule> {
    val outgoing = loaded.associateWith { linkedSetOf<ModuleKey>() }.toMutableMap()
    val indegree = loaded.associateWith { 0 }.toMutableMap()
    loaded.forEach { consumer ->
        val module = selected.getValue(consumer.pluginId).module(consumer.moduleId)
        module.dependencies.forEach { dependency ->
            val provider = dependency.resolveAgainst(selected, loaded) ?: return@forEach
            if (outgoing.getValue(provider).add(consumer)) {
                indegree[consumer] = indegree.getValue(consumer) + 1
            }
        }
    }
    val ready = PriorityQueue<ModuleKey>().apply {
        addAll(indegree.filterValues { it == 0 }.keys)
    }
    val result = ArrayList<LoadedPluginModule>(loaded.size)
    while (ready.isNotEmpty()) {
        val key = ready.remove()
        val plugin = selected.getValue(key.pluginId)
        result += LoadedPluginModule(plugin, plugin.module(key.moduleId))
        outgoing.getValue(key).sorted().forEach { consumer ->
            val next = indegree.getValue(consumer) - 1
            indegree[consumer] = next
            if (next == 0) ready += consumer
        }
    }
    check(result.size == loaded.size) { "loaded module graph unexpectedly contains a cycle" }
    return result
}

private fun InstalledPluginPackage.module(moduleId: String): ModuleModel =
    admitted.manifest.modules.single { it.id == moduleId }

private class ResolutionFailure(message: String) : IllegalArgumentException(message)
