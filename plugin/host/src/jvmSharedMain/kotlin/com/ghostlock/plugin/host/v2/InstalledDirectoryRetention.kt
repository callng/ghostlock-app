package com.ghostlock.plugin.host.v2

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Collections

class InstalledDirectoryRetention(pluginRoot: Path) {
    private val pluginRoot = pluginRoot.toAbsolutePath().normalize()
    private val markerRoot = this.pluginRoot.parent.resolve("pending-deletions")
    private val retainCounts = HashMap<Path, Int>()
    private val pendingDeletion = HashSet<Path>()

    @Synchronized
    fun retain(directories: Collection<Path>): RetainedInstalledDirectories {
        val exact = directories.map { it.toAbsolutePath().normalize() }.distinct()
        exact.forEach { path -> retainCounts[path] = retainCounts.getOrDefault(path, 0) + 1 }
        return RetainedInstalledDirectories(this, exact)
    }

    @Synchronized
    fun requestDeletion(directory: Path, identity: PluginPackageIdentity): Boolean {
        val exact = directory.toAbsolutePath().normalize()
        require(exact.parent?.parent == pluginRoot && exact.parent.fileName.toString() == identity.pluginId) {
            "deletion target does not match plugin identity"
        }
        require(exact.fileName.toString() == identity.directoryName) {
            "deletion target does not match version-target identity"
        }
        persistMarker(exact, identity)
        if (retainCounts.getOrDefault(exact, 0) > 0) {
            pendingDeletion.add(exact)
            return false
        }
        cleanupMarker(markerPath(exact))
        return true
    }

    @Synchronized
    fun recoverPendingDeletions(): List<String> {
        if (Files.notExists(markerRoot, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        if (!Files.isDirectory(markerRoot, LinkOption.NOFOLLOW_LINKS)) {
            return listOf("pending deletion state is not a directory")
        }
        val failures = ArrayList<String>()
        Files.list(markerRoot).use { markers ->
            markers.filter { it.fileName.toString().endsWith(".pending") }.sorted().forEach { marker ->
                try {
                    val target = markerTarget(marker)
                    if (retainCounts.getOrDefault(target, 0) == 0) {
                        cleanupMarker(marker)
                    } else {
                        pendingDeletion.add(target)
                    }
                } catch (error: Exception) {
                    failures += "${marker.fileName}: ${error.message ?: error::class.java.simpleName}"
                }
            }
        }
        return failures
    }

    @Synchronized
    internal fun release(directories: List<Path>) {
        directories.forEach { path ->
            val remaining = requireNotNull(retainCounts[path]) - 1
            if (remaining == 0) {
                retainCounts.remove(path)
                if (path in pendingDeletion) {
                    val marker = markerPath(path)
                    if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) cleanupMarker(marker)
                    pendingDeletion.remove(path)
                }
            } else {
                retainCounts[path] = remaining
            }
        }
    }

    private fun persistMarker(directory: Path, identity: PluginPackageIdentity) {
        require(directory.parent?.parent == pluginRoot) {
            "deferred deletion target is outside plugin root"
        }
        atomicWrite(
            markerPath(directory),
            "${directory.parent.fileName}\n${directory.fileName}\n${identity.semanticContentRoot}\n".encodeToByteArray(),
        )
    }

    private fun markerPath(directory: Path): Path {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(directory.toString().encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        return markerRoot.resolve("$digest.pending")
    }

    private fun markerTarget(marker: Path): Path {
        require(Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) {
            "pending deletion marker is not a regular file"
        }
        val lines = Files.readAllLines(marker)
        require(lines.size == 3) { "invalid pending deletion marker" }
        val target = pluginRoot.resolve(lines[0]).resolve(lines[1]).normalize()
        require(target.parent?.parent == pluginRoot) { "pending deletion target escapes plugin root" }
        require(marker == markerPath(target)) { "pending deletion marker identity mismatch" }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            requireMarkerIdentity(target, lines)
        }
        return target
    }

    private fun cleanupMarker(marker: Path) {
        val target = markerTarget(marker)
        val tombstone = marker.resolveSibling(marker.fileName.toString().removeSuffix(".pending") + ".payload")
        require(!(Files.exists(target, LinkOption.NOFOLLOW_LINKS) && Files.exists(tombstone, LinkOption.NOFOLLOW_LINKS))) {
            "pending deletion has both live target and tombstone"
        }
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(target, tombstone, StandardCopyOption.ATOMIC_MOVE)
        }
        if (Files.exists(tombstone, LinkOption.NOFOLLOW_LINKS)) {
            val lines = Files.readAllLines(marker)
            requireMarkerIdentity(tombstone, lines)
            deleteTree(tombstone)
        }
        Files.delete(marker)
    }

    private fun requireMarkerIdentity(directory: Path, markerLines: List<String>) {
        val installedIdentity = PluginDirectoryReader.readIdentity(directory)
        require(installedIdentity.pluginId == markerLines[0]) { "pending deletion plugin id mismatch" }
        require(installedIdentity.directoryName == markerLines[1]) { "pending deletion target mismatch" }
        require(installedIdentity.semanticContentRoot == markerLines[2]) {
            "pending deletion exact content identity mismatch"
        }
    }
}

class RetainedInstalledDirectories internal constructor(
    private val owner: InstalledDirectoryRetention,
    directories: List<Path>,
) : AutoCloseable {
    val directories: List<Path> = Collections.unmodifiableList(directories.toList())
    private var closed = false

    @Synchronized
    internal fun retainAgain(directories: Collection<Path> = this.directories): RetainedInstalledDirectories {
        check(!closed) { "installed directory retention is closed" }
        val requested = directories.map { it.toAbsolutePath().normalize() }
        require(requested.all(this.directories::contains)) {
            "cannot retain an installed directory outside the retained set"
        }
        return owner.retain(requested)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        owner.release(directories)
    }
}
