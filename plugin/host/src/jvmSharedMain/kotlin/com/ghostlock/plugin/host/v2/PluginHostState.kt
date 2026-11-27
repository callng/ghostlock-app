package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.core.v2.ArchitectureModel
import com.ghostlock.plugin.core.v2.PlatformModel
import com.ghostlock.plugin.core.v2.PluginMetadataCodecV2
import com.ghostlock.plugin.core.v2.TargetModel
import java.nio.charset.StandardCharsets
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

internal class PluginSelectionStore(private val root: Path) {
    private val selectionsRoot = root.resolve("selections")
    private val json = Json { ignoreUnknownKeys = false }

    fun readAll(): SelectionSnapshot {
        if (!Files.isDirectory(selectionsRoot)) return SelectionSnapshot(emptyMap(), emptySet())
        val selections = LinkedHashMap<String, PluginSelection>()
        val corrupt = LinkedHashSet<String>()
        Files.list(selectionsRoot).use { files ->
            files.sorted().forEach { file ->
                val name = file.fileName.toString()
                if (!name.endsWith(".json")) return@forEach
                val pluginId = name.removeSuffix(".json")
                try {
                    PluginMetadataCodecV2.requireIdentifier(pluginId)
                    require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                        "selection is not a regular file"
                    }
                    val selection = decode(Files.readString(file, StandardCharsets.UTF_8))
                    require(selection.pluginId == pluginId) { "selection filename differs from plugin id" }
                    selections[pluginId] = selection
                } catch (_: Exception) {
                    runCatching { PluginMetadataCodecV2.requireIdentifier(pluginId) }
                        .onSuccess { corrupt += pluginId }
                }
            }
        }
        return SelectionSnapshot(selections.toMap(), corrupt.toSet())
    }

    fun write(selection: PluginSelection) {
        atomicWrite(
            selectionsRoot.resolve("${selection.pluginId}.json"),
            encode(selection).toString().encodeToByteArray(),
        )
    }

    fun reconcileBundled(
        inventory: InstalledInventory,
        bundledIdentities: Set<PluginPackageIdentity>,
        compatibility: HostCompatibility,
        disabled: DisabledPluginsSnapshot,
    ): List<PluginSelection> {
        if (disabled is DisabledPluginsSnapshot.FailSafe) return emptyList()
        val current = readAll()
        val created = ArrayList<PluginSelection>()
        inventory.packages
            .filter { it.identity in bundledIdentities && compatibility.accepts(it.admitted) }
            .groupBy { it.identity.pluginId }
            .forEach { (pluginId, packages) ->
                if (pluginId in current.selections || pluginId in current.corruptPluginIds) return@forEach
                val selected = packages.maxWithOrNull(
                    compareBy<InstalledPluginPackage> { it.identity.versionCode }
                        .thenBy { it.identity.semanticContentRoot },
                ) ?: return@forEach
                val selection = PluginSelection(
                    pluginId = pluginId,
                    selected = selected.identity,
                    lastKnownGood = null,
                    source = PluginSelectionSource.BUNDLED,
                )
                write(selection)
                created += selection
            }
        return created
    }

    private fun encode(selection: PluginSelection): JsonObject = JsonObject(
        linkedMapOf(
            "pluginId" to JsonPrimitive(selection.pluginId),
            "selected" to (selection.selected?.let(::encodeIdentity) ?: JsonNull),
            "lastKnownGood" to (selection.lastKnownGood?.let(::encodeIdentity) ?: JsonNull),
            "source" to JsonPrimitive(selection.source.name),
        ),
    )

    private fun decode(source: String): PluginSelection {
        val root = json.parseToJsonElement(source).jsonObject
        require(root.keys == setOf("pluginId", "selected", "lastKnownGood", "source")) {
            "selection has missing or unknown fields"
        }
        return PluginSelection(
            pluginId = PluginMetadataCodecV2.requireIdentifier(root.requiredString("pluginId")),
            selected = root["selected"].identityOrNull(),
            lastKnownGood = root["lastKnownGood"].identityOrNull(),
            source = PluginSelectionSource.valueOf(root.requiredString("source")),
        )
    }
}

internal class DisabledPluginsStore(private val root: Path) {
    private val path = root.resolve("disabled-plugins.txt")
    private val repairMarker = root.resolve("disabled-plugins.repair-in-progress")

    fun read(): DisabledPluginsSnapshot {
        if (Files.exists(repairMarker, LinkOption.NOFOLLOW_LINKS)) {
            return DisabledPluginsSnapshot.FailSafe("disabled state repair did not complete")
        }
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            return DisabledPluginsSnapshot.Available(emptySet())
        }
        return try {
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                "disabled state is not a regular file"
            }
            val ids = Files.readAllLines(path, StandardCharsets.UTF_8).map { line ->
                require(line.isNotBlank() && line == line.trim()) { "invalid disabled plugin line" }
                PluginMetadataCodecV2.requireIdentifier(line)
            }
            require(ids.size == ids.toSet().size) { "duplicate disabled plugin id" }
            DisabledPluginsSnapshot.Available(ids.toSet())
        } catch (error: Exception) {
            DisabledPluginsSnapshot.FailSafe(error.message ?: "disabled state is unreadable")
        }
    }

    fun replace(pluginIds: Set<String>) {
        val canonical = pluginIds.map(PluginMetadataCodecV2::requireIdentifier).sorted()
        val content = if (canonical.isEmpty()) byteArrayOf() else (canonical.joinToString("\n") + "\n").encodeToByteArray()
        require(
            Files.notExists(path, LinkOption.NOFOLLOW_LINKS) ||
                Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS),
        ) { "abnormal disabled state requires explicit repair" }
        atomicWrite(path, content)
    }

    fun repair(pluginIds: Set<String>) {
        val canonical = pluginIds.map(PluginMetadataCodecV2::requireIdentifier).sorted()
        val content = if (canonical.isEmpty()) byteArrayOf() else (canonical.joinToString("\n") + "\n").encodeToByteArray()
        atomicWrite(repairMarker, byteArrayOf())
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(
                path,
                root.resolve("disabled-plugins.txt.corrupt-${java.util.UUID.randomUUID()}"),
                StandardCopyOption.ATOMIC_MOVE,
            )
        }
        atomicWrite(path, content)
        Files.delete(repairMarker)
        FileChannel.open(root, StandardOpenOption.READ).use { it.force(true) }
    }
}

private fun encodeIdentity(identity: PluginPackageIdentity): JsonObject = JsonObject(
    linkedMapOf(
        "pluginId" to JsonPrimitive(identity.pluginId),
        "versionCode" to JsonPrimitive(identity.versionCode),
        "target" to JsonObject(
            linkedMapOf(
                "platform" to JsonPrimitive(identity.target.platform.name),
                "architecture" to JsonPrimitive(identity.target.architecture.name),
                "minimumPlatformVersion" to (
                    identity.target.minimumPlatformVersion?.let(::JsonPrimitive) ?: JsonNull
                    ),
            ),
        ),
        "semanticContentRoot" to JsonPrimitive(identity.semanticContentRoot),
    ),
)

private fun kotlinx.serialization.json.JsonElement?.identityOrNull(): PluginPackageIdentity? {
    if (this == null || this is JsonNull) return null
    val root = jsonObject
    require(root.keys == setOf("pluginId", "versionCode", "target", "semanticContentRoot"))
    val target = root.getValue("target").jsonObject
    require(target.keys == setOf("platform", "architecture", "minimumPlatformVersion"))
    val minimum = target.getValue("minimumPlatformVersion").let {
        if (it is JsonNull) null else it.jsonPrimitive.content.toInt()
    }
    return PluginPackageIdentity(
        pluginId = PluginMetadataCodecV2.requireIdentifier(root.requiredString("pluginId")),
        versionCode = root.getValue("versionCode").jsonPrimitive.long,
        target = TargetModel(
            platform = PlatformModel.valueOf(target.requiredString("platform")),
            architecture = ArchitectureModel.valueOf(target.requiredString("architecture")),
            minimumPlatformVersion = minimum,
        ),
        semanticContentRoot = root.requiredString("semanticContentRoot"),
    )
}

private fun JsonObject.requiredString(name: String): String =
    getValue(name).jsonPrimitive.content
