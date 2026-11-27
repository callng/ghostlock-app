package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.core.v2.PlatformModel
import com.ghostlock.plugin.core.v2.PluginMetadataCodecV2
import java.io.ByteArrayInputStream
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.LinkOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.util.Comparator
import java.util.UUID
import java.util.zip.ZipInputStream

class PluginPackageInstaller(
    private val root: Path,
    private val compatibility: HostCompatibility,
) {
    private val pluginsRoot = root.resolve("plugins")
    private val stagingRoot = root.resolve("staging")

    fun install(archive: Path): InstalledPluginPackage {
        Files.createDirectories(stagingRoot)
        val staging = Files.createDirectory(stagingRoot.resolve(UUID.randomUUID().toString()))
        try {
            extract(archive, staging)
            var installed = PluginDirectoryReader.read(staging, requireSealedAndroidCodeRoots = false)
            require(compatibility.accepts(installed.admitted)) { "plugin is incompatible with this Host" }
            val destination = pluginsRoot
                .resolve(installed.identity.pluginId)
                .resolve(installed.identity.directoryName)
            require(destination.parent.parent == pluginsRoot) { "invalid plugin install destination" }
            sealAndroidCodeRoots(installed)
            installed = PluginDirectoryReader.read(staging)
            Files.createDirectories(destination.parent)
            if (Files.exists(destination)) {
                val existing = PluginDirectoryReader.read(destination)
                require(existing.identity == installed.identity) {
                    "different package content already occupies $destination"
                }
                deleteTree(staging)
                return existing
            }
            try {
                Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE)
            } catch (error: AtomicMoveNotSupportedException) {
                throw IllegalStateException("plugin store does not support atomic directory commit", error)
            }
            return installed.copy(directory = destination)
        } catch (error: Throwable) {
            if (Files.exists(staging)) deleteTree(staging)
            throw error
        }
    }

    private fun extract(archive: Path, destination: Path) {
        val seen = HashSet<String>()
        Files.newInputStream(archive).use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = requireArchivePath(entry.name)
                    require(seen.add(entry.name)) { "duplicate ZIP entry ${entry.name}" }
                    val output = destination.resolve(path).normalize()
                    require(output.startsWith(destination)) { "ZIP entry escapes staging directory" }
                    if (entry.isDirectory) {
                        Files.createDirectories(output)
                    } else {
                        Files.createDirectories(output.parent)
                        Files.newOutputStream(output, StandardOpenOption.CREATE_NEW).use(zip::copyTo)
                    }
                    zip.closeEntry()
                }
            }
        }
        require("manifest.json" in seen) { "ZIP is missing manifest.json" }
    }

    private fun sealAndroidCodeRoots(plugin: InstalledPluginPackage) {
        if (plugin.admitted.manifest.target.platform != PlatformModel.ANDROID) return
        plugin.admitted.manifest.modules.flatMap { it.codeRoots }.distinct().forEach { relative ->
            val codeRoot = plugin.directory.resolve(relative)
            try {
                Files.setPosixFilePermissions(
                    codeRoot,
                    setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.GROUP_READ, PosixFilePermission.OTHERS_READ),
                )
            } catch (_: UnsupportedOperationException) {
                check(codeRoot.toFile().setWritable(false, false)) { "cannot seal code root $relative" }
            }
        }
    }
}

class PluginInventoryScanner(private val root: Path) {
    fun scan(): InstalledInventory {
        val pluginsRoot = root.resolve("plugins")
        if (!Files.isDirectory(pluginsRoot)) return InstalledInventory(emptyList(), emptyList())
        val valid = ArrayList<InstalledPluginPackage>()
        val invalid = ArrayList<InvalidInstalledPackage>()
        Files.list(pluginsRoot).use { pluginDirs ->
            pluginDirs.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.sorted().forEach { pluginDir ->
                Files.list(pluginDir).use { versions ->
                    versions.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }.sorted().forEach { directory ->
                        try {
                            val installed = PluginDirectoryReader.read(directory)
                            require(installed.identity.pluginId == pluginDir.fileName.toString()) {
                                "plugin directory id differs from manifest"
                            }
                            require(installed.identity.directoryName == directory.fileName.toString()) {
                                "version-target directory differs from manifest"
                            }
                            valid += installed
                        } catch (error: Exception) {
                            invalid += InvalidInstalledPackage(directory, error.message ?: error::class.java.simpleName)
                        }
                    }
                }
            }
        }
        return InstalledInventory(valid, invalid)
    }
}

internal object PluginDirectoryReader {
    fun readIdentity(directory: Path): PluginPackageIdentity {
        val manifestPath = directory.resolve("manifest.json")
        require(Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)) {
            "manifest is not a regular file"
        }
        val manifest = PluginMetadataCodecV2.decodeManifest(Files.readString(manifestPath, StandardCharsets.UTF_8))
        val exact = PluginMetadataCodecV2.exactPackageObject(manifest)
        return PluginPackageIdentity(
            pluginId = exact.plugin.id,
            versionCode = exact.plugin.versionCode,
            target = exact.target,
            semanticContentRoot = exact.semanticContentRoot,
        )
    }

    fun read(directory: Path, requireSealedAndroidCodeRoots: Boolean = true): InstalledPluginPackage {
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) { "installed package is not a directory" }
        val manifestPath = directory.resolve("manifest.json")
        require(Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)) { "manifest is not a regular file" }
        val manifestSource = Files.readString(manifestPath, StandardCharsets.UTF_8)
        val decoded = PluginMetadataCodecV2.decodeManifest(manifestSource)
        val declared = decoded.files.associateBy { it.path }
        val actual = Files.walk(directory).use { paths ->
            paths.peek { path -> require(!Files.isSymbolicLink(path)) { "installed package contains a symbolic link" } }
                .filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                .map { directory.relativize(it).joinToString("/") }
                .filter { it != "manifest.json" }
                .toList()
                .toSet()
        }
        require(actual == declared.keys) {
            "installed payload files differ from manifest: missing=${declared.keys - actual}, extra=${actual - declared.keys}"
        }
        decoded.files.forEach { file ->
            val actualHash = sha256(Files.readAllBytes(directory.resolve(file.path)))
            require(actualHash == file.sha256) { "content hash mismatch for ${file.path}" }
        }
        val admitted = PluginMetadataCodecV2.admitManifest(manifestSource) { moduleId, resourcePath ->
            val module = decoded.modules.singleOrNull { it.id == moduleId } ?: return@admitManifest null
            module.codeRoots.firstNotNullOfOrNull { root ->
                zipEntry(Files.readAllBytes(directory.resolve(root)), resourcePath)
            }
        }
        if (requireSealedAndroidCodeRoots && admitted.manifest.target.platform == PlatformModel.ANDROID) {
            admitted.manifest.modules.flatMap { it.codeRoots }.distinct().forEach { relative ->
                val path = directory.resolve(relative)
                val writable = try {
                    Files.getPosixFilePermissions(path).any {
                        it == PosixFilePermission.OWNER_WRITE ||
                            it == PosixFilePermission.GROUP_WRITE ||
                            it == PosixFilePermission.OTHERS_WRITE
                    }
                } catch (_: UnsupportedOperationException) {
                    path.toFile().canWrite()
                }
                require(!writable) { "Android code root is writable: $relative" }
            }
        }
        return InstalledPluginPackage(
            identity = PluginPackageIdentity.from(admitted),
            directory = directory,
            admitted = admitted,
        )
    }
}

internal fun atomicWrite(path: Path, content: ByteArray) {
    Files.createDirectories(path.parent)
    val temporary = path.parent.resolve(".${path.fileName}.${UUID.randomUUID()}.tmp")
    try {
        FileChannel.open(
            temporary,
            StandardOpenOption.CREATE_NEW,
            StandardOpenOption.WRITE,
        ).use { channel ->
            val buffer = java.nio.ByteBuffer.wrap(content)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
        try {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: AtomicMoveNotSupportedException) {
            throw IllegalStateException("plugin state store does not support atomic replace", error)
        }
        FileChannel.open(path.parent, StandardOpenOption.READ).use { it.force(true) }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

internal fun requireArchivePath(value: String): Path {
    require(value.isNotEmpty() && !value.startsWith('/') && '\u0000' !in value && '\\' !in value) {
        "invalid ZIP entry path"
    }
    val segments = value.removeSuffix("/").split('/')
    require(segments.isNotEmpty() && segments.none { it.isEmpty() || it == "." || it == ".." }) {
        "invalid ZIP entry path"
    }
    return Path.of(segments.first(), *segments.drop(1).toTypedArray())
}

private fun zipEntry(bytes: ByteArray, expected: String): ByteArray? {
    var result: ByteArray? = null
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        val seen = HashSet<String>()
        while (true) {
            val entry = zip.nextEntry ?: break
            require(seen.add(entry.name)) { "duplicate code-root ZIP entry ${entry.name}" }
            if (!entry.isDirectory && entry.name == expected) result = zip.readBytes()
        }
    }
    return result
}

private fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun deleteTree(root: Path) {
    if (!Files.exists(root)) return
    Files.walk(root).sorted(Comparator.reverseOrder()).forEach(Files::delete)
}
