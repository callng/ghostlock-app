package com.ghostlock.plugin.host.v2

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class StoredPluginIdentity(
    val id: String,
    val versionCode: Long,
    val platform: String,
    val architecture: String,
    val minimumPlatformVersion: Int?,
    val semanticContentRoot: String,
)

@Serializable
internal data class StoredExactRef(
    val plugin: StoredPluginIdentity,
    val moduleId: String,
    val extensionPointId: String,
    val extensionId: String,
)

@Serializable
internal data class StoredResourceRef(
    val plugin: StoredPluginIdentity,
    val moduleId: String,
    val resourceId: String,
)

@Serializable
internal data class StoredConfiguration(
    val recordId: String,
    val ownerPluginId: String,
    val typeLocalId: String,
    val payloadDigest: String,
    val displayName: String,
    val originKind: String,
    val originExtension: StoredExactRef? = null,
    val originResource: StoredResourceRef? = null,
    val originRecordId: String? = null,
    val deleted: Boolean = false,
    val revision: Long = 1,
    val targetScheme: String? = null,
    val targetValue: String? = null,
    val recordState: String = "READY",
    val available: Boolean = true,
    val verification: String = "UNVERIFIED",
    val repositoryMetadata: String? = null,
    val createdAtEpochMillis: Long = 0,
    val updatedAtEpochMillis: Long = 0,
    val lastSuccessfulAtEpochMillis: Long? = null,
)

internal fun StoredConfiguration.requireRunEligible(ref: com.ghostlock.plugin.api.v2.ConfigurationRef<*>) {
    require(!deleted && recordId == ref.recordId.value && ownerPluginId == ref.typeId.ownerPluginId &&
        typeLocalId == ref.typeId.localId && revision == ref.revision && payloadDigest == ref.payloadDigest) {
        "configuration ref does not match the stored record"
    }
    require(available && recordState == com.ghostlock.plugin.api.v2.ConfigurationRecordState.READY.name) {
        "configuration record is not available for a run"
    }
}

@Serializable
internal data class StoredArtifact(
    val artifactId: String,
    val kind: String,
    val payloadDigest: String,
    val displayName: String,
    val mediaType: String,
    val originKind: String,
    val originExtension: StoredExactRef? = null,
    val originResource: StoredResourceRef? = null,
    val originArtifactId: String? = null,
    val deleted: Boolean = false,
)

@Serializable
internal data class StoredSelection(
    val key: String,
    val recordId: String?,
    val revision: Long,
)

internal sealed interface CatalogSelectResult {
    data class Applied(val selection: StoredSelection) : CatalogSelectResult
    data class RevisionConflict(val current: StoredSelection) : CatalogSelectResult
    data object Unavailable : CatalogSelectResult
}

@Serializable
private data class CatalogEvent(
    val kind: String,
    val configuration: StoredConfiguration? = null,
    val artifact: StoredArtifact? = null,
    val selection: StoredSelection? = null,
    val targetId: String? = null,
    val expectedDigest: String? = null,
    val expectedRevision: Long? = null,
    val expectedRecordId: String? = null,
)

@Serializable
private data class UnsignedCommit(
    val sequence: Long,
    val id: String,
    val events: List<CatalogEvent>,
)

@Serializable
private data class SignedCommit(
    val sequence: Long,
    val id: String,
    val events: List<CatalogEvent>,
    val selfDigest: String,
)

internal class PluginDataCatalog(
    private val root: Path,
    private val validateConfiguration: (StoredConfiguration) -> Unit,
    private val validateArtifact: (StoredArtifact) -> Unit,
) {
    private val json = Json {
        encodeDefaults = true
        explicitNulls = true
        ignoreUnknownKeys = false
    }
    private val commits = root.resolve("catalog/commits")
    private val quarantine = root.resolve("quarantine")
    private var nextSequence = 1L
    private val configurations = LinkedHashMap<String, StoredConfiguration>()
    private val artifacts = LinkedHashMap<String, StoredArtifact>()
    private val selections = LinkedHashMap<String, StoredSelection>()

    init {
        createNoFollowDirectories(root, Path.of("catalog", "commits"))
        createNoFollowDirectories(root, Path.of("quarantine"))
        replay()
    }

    @Synchronized fun configuration(id: String): StoredConfiguration? = configurations[id]
    @Synchronized fun artifact(id: String): StoredArtifact? = artifacts[id]
    @Synchronized fun selection(key: String): StoredSelection? = selections[key]
    @Synchronized fun configurationSnapshot(): Map<String, StoredConfiguration> = LinkedHashMap(configurations)
    @Synchronized fun artifactSnapshot(): Map<String, StoredArtifact> = LinkedHashMap(artifacts)

    @Synchronized
    fun createConfiguration(value: StoredConfiguration) = publish(
        listOf(CatalogEvent(kind = "configuration-create", configuration = value)),
    )

    @Synchronized
    fun updateConfiguration(value: StoredConfiguration, expectedRevision: Long, expectedDigest: String) = publish(
        listOf(
            CatalogEvent(
                kind = "configuration-update",
                configuration = value,
                expectedRevision = expectedRevision,
                expectedDigest = expectedDigest,
            ),
        ),
    )

    @Synchronized
    fun createArtifact(value: StoredArtifact) = publish(
        listOf(CatalogEvent(kind = "artifact-create", artifact = value)),
    )

    @Synchronized
    fun createPackageRecords(
        configurations: List<StoredConfiguration>,
        artifacts: List<StoredArtifact>,
    ) = publish(
        configurations.map { CatalogEvent(kind = "configuration-create", configuration = it) } +
            artifacts.map { CatalogEvent(kind = "artifact-create", artifact = it) },
    )

    @Synchronized
    fun deleteConfiguration(recordId: String, expectedDigest: String): Boolean {
        val current = configurations[recordId] ?: return false
        if (current.deleted || current.payloadDigest != expectedDigest || selections.values.any { it.recordId == recordId }) {
            return false
        }
        publish(
            listOf(
                CatalogEvent(
                    kind = "configuration-delete",
                    targetId = recordId,
                    expectedDigest = expectedDigest,
                ),
            ),
        )
        return true
    }

    @Synchronized
    fun deleteArtifact(artifactId: String, expectedDigest: String) = publish(
        listOf(
            CatalogEvent(
                kind = "artifact-delete",
                targetId = artifactId,
                expectedDigest = expectedDigest,
            ),
        ),
    )

    @Synchronized
    fun select(value: StoredSelection, expectedRevision: Long, expectedRecordId: String?): CatalogSelectResult {
        val current = selections[value.key] ?: StoredSelection(value.key, null, 0)
        if (current.revision != expectedRevision || current.recordId != expectedRecordId) {
            return CatalogSelectResult.RevisionConflict(current)
        }
        if (value.recordId != null && configurations[value.recordId]?.deleted != false) {
            return CatalogSelectResult.Unavailable
        }
        publish(
            listOf(
                CatalogEvent(
                    kind = "selection-update",
                    selection = value,
                    expectedRevision = expectedRevision,
                    expectedRecordId = expectedRecordId,
                ),
            ),
        )
        return CatalogSelectResult.Applied(value)
    }

    private fun replay() {
        val listed = Files.list(commits).use { it.toList() }
        val malformed = listed.filter { path ->
            !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ||
                runCatching { sequenceFromName(path.fileName.toString()) }.isFailure
        }
        malformed.forEach { quarantine(it, "invalid-commit-filename") }
        val candidates = (listed - malformed.toSet())
            .sortedWith(compareBy<Path> { sequenceFromName(it.fileName.toString()) }.thenBy { it.fileName.toString() })
        val duplicateSequences = candidates.groupBy { sequenceFromName(it.fileName.toString()) }
            .filterValues { it.size > 1 }.keys
        val duplicateIds = candidates.mapNotNull { path ->
            runCatching {
                json.decodeFromString(SignedCommit.serializer(), Files.readString(path, StandardCharsets.UTF_8)).id
            }.getOrNull()
        }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        candidates.forEach { path ->
            try {
                val bytes = Files.readAllBytes(path)
                val signed = json.decodeFromString(SignedCommit.serializer(), bytes.toString(StandardCharsets.UTF_8))
                require(signed.sequence == sequenceFromName(path.fileName.toString())) { "commit filename sequence differs" }
                require(path.fileName.toString() == "%020d-%s.json".format(signed.sequence, signed.id)) {
                    "commit filename identity differs"
                }
                require(signed.sequence !in duplicateSequences) { "duplicate commit sequence" }
                require(signed.id !in duplicateIds) { "duplicate commit id" }
                val unsigned = UnsignedCommit(signed.sequence, signed.id, signed.events)
                require(dataSha256(canonical(unsigned)) == signed.selfDigest) { "commit self digest differs" }
                require(bytes.contentEquals(canonical(signed))) { "commit is not canonical JSON" }
                apply(signed.events, configurations.toMutableMap(), artifacts.toMutableMap(), selections.toMutableMap())
                apply(signed.events, configurations, artifacts, selections)
                nextSequence = maxOf(nextSequence, signed.sequence + 1)
            } catch (error: Throwable) {
                quarantine(path, error.message ?: "invalid-commit")
            }
        }
    }

    private fun publish(events: List<CatalogEvent>) {
        apply(events, configurations.toMutableMap(), artifacts.toMutableMap(), selections.toMutableMap())
        val sequence = nextSequence++
        val id = UUID.randomUUID().toString()
        val unsigned = UnsignedCommit(sequence, id, events)
        val signed = SignedCommit(sequence, id, events, dataSha256(canonical(unsigned)))
        val name = "%020d-%s.json".format(sequence, id)
        val destination = commits.resolve(name)
        atomicWriteNew(destination, canonical(signed))
        apply(events, configurations, artifacts, selections)
    }

    private fun apply(
        events: List<CatalogEvent>,
        configurationState: MutableMap<String, StoredConfiguration>,
        artifactState: MutableMap<String, StoredArtifact>,
        selectionState: MutableMap<String, StoredSelection>,
    ) {
        events.forEach { event ->
            when (event.kind) {
                "configuration-create" -> {
                    val value = requireNotNull(event.configuration)
                    require(value.recordId !in configurationState) { "configuration record already exists" }
                    require(!value.deleted) { "new configuration record is already deleted" }
                    validateConfiguration(value)
                    configurationState[value.recordId] = value
                }
                "configuration-update" -> {
                    val value = requireNotNull(event.configuration)
                    val current = requireNotNull(configurationState[value.recordId]) { "configuration record is missing" }
                    require(!current.deleted && current.revision == event.expectedRevision &&
                        current.payloadDigest == event.expectedDigest) { "configuration revision CAS failed" }
                    require(value.ownerPluginId == current.ownerPluginId && value.typeLocalId == current.typeLocalId) {
                        "configuration update cannot change type identity"
                    }
                    require(value.revision == current.revision + 1 && !value.deleted) {
                        "configuration update revision is not monotonic"
                    }
                    validateConfiguration(value)
                    configurationState[value.recordId] = value
                }
                "artifact-create" -> {
                    val value = requireNotNull(event.artifact)
                    require(value.artifactId !in artifactState) { "artifact record already exists" }
                    require(!value.deleted) { "new artifact record is already deleted" }
                    validateArtifact(value)
                    artifactState[value.artifactId] = value
                }
                "configuration-delete" -> {
                    val id = requireNotNull(event.targetId)
                    val current = requireNotNull(configurationState[id]) { "configuration record is missing" }
                    require(!current.deleted && current.payloadDigest == event.expectedDigest) {
                        "configuration delete precondition failed"
                    }
                    require(selectionState.values.none { it.recordId == id }) {
                        "selected configuration cannot be deleted"
                    }
                    configurationState[id] = current.copy(deleted = true)
                }
                "artifact-delete" -> {
                    val id = requireNotNull(event.targetId)
                    val current = requireNotNull(artifactState[id]) { "artifact record is missing" }
                    require(!current.deleted && current.payloadDigest == event.expectedDigest) {
                        "artifact delete precondition failed"
                    }
                    artifactState[id] = current.copy(deleted = true)
                }
                "selection-update" -> {
                    val value = requireNotNull(event.selection)
                    val current = selectionState[value.key] ?: StoredSelection(value.key, null, 0)
                    require(current.revision == event.expectedRevision && current.recordId == event.expectedRecordId) {
                        "selection precondition failed"
                    }
                    require(value.revision == current.revision + 1) { "selection revision is not monotonic" }
                    value.recordId?.let { selected ->
                        require(configurationState[selected]?.deleted == false) { "selected configuration is unavailable" }
                    }
                    selectionState[value.key] = value
                }
                else -> error("unknown catalog event ${event.kind}")
            }
        }
    }

    private fun quarantine(path: Path, reason: String) {
        val safe = reason.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "invalid" }
        var target = quarantine.resolve("${path.fileName}-$safe")
        var suffix = 1
        while (Files.exists(target)) target = quarantine.resolve("${path.fileName}-$safe-${suffix++}")
        Files.move(path, target, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun canonical(value: UnsignedCommit): ByteArray = json.encodeToString(value).encodeToByteArray()
    private fun canonical(value: SignedCommit): ByteArray = json.encodeToString(value).encodeToByteArray()
}

internal fun atomicWriteNew(path: Path, content: ByteArray) {
    Files.createDirectories(path.parent)
    val temporary = path.parent.resolve(".${path.fileName}.${UUID.randomUUID()}.tmp")
    try {
        java.nio.channels.FileChannel.open(
            temporary,
            java.nio.file.StandardOpenOption.CREATE_NEW,
            java.nio.file.StandardOpenOption.WRITE,
        ).use { channel ->
            val buffer = java.nio.ByteBuffer.wrap(content)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
        Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE)
        java.nio.channels.FileChannel.open(path.parent, java.nio.file.StandardOpenOption.READ).use { it.force(true) }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

internal fun dataSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun sequenceFromName(name: String): Long =
    name.substringBefore('-').toLongOrNull() ?: throw IllegalArgumentException("invalid commit filename")

internal fun createNoFollowDirectories(root: Path, relative: Path) {
    require(!relative.isAbsolute && relative.none { it.toString() == ".." }) { "data directory path escapes root" }
    if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
        require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(root)) {
            "data root is not a no-follow directory"
        }
    } else {
        Files.createDirectory(root)
    }
    var current = root
    relative.forEach { segment ->
        current = current.resolve(segment.toString())
        if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
            require(Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(current)) {
                "data path contains a symbolic link or non-directory"
            }
        } else {
            Files.createDirectory(current)
        }
    }
}

internal fun requireNoFollowFile(root: Path, path: Path) {
    require(path.normalize().startsWith(root.normalize())) { "path escapes authority root" }
    require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(root)) {
        "authority root is not a no-follow directory"
    }
    var current = root
    root.relativize(path).forEachIndexed { index, segment ->
        current = current.resolve(segment.toString())
        require(!Files.isSymbolicLink(current)) { "path contains a symbolic link" }
        if (index < root.relativize(path).nameCount - 1) {
            require(Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) { "path parent is not a directory" }
        }
    }
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "path is not a regular file" }
}
