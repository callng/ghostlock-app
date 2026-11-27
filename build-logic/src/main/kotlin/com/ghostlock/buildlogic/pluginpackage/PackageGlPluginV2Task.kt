package com.ghostlock.buildlogic.pluginpackage

import com.fasterxml.jackson.core.StreamReadFeature
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.json.JsonMapper
import com.networknt.schema.InputFormat
import com.networknt.schema.SchemaRegistry
import com.networknt.schema.dialect.Dialects
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** Assembles prepared bytes; admission semantics and content-root identity remain owned by plugin:core. */
abstract class PackageGlPluginV2Task : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packageDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val schemaFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifestFile: RegularFileProperty

    @get:OutputFile
    abstract val archiveFile: RegularFileProperty

    @TaskAction
    fun packagePlugin() {
        val output = archiveFile.get().asFile
        requireBuild(output.name.endsWith(".glplugin.zip")) { "plugin archive must end with .glplugin.zip" }
        Files.deleteIfExists(output.toPath())
        val temporary = output.resolveSibling("${output.name}.part")
        Files.deleteIfExists(temporary.toPath())

        val root = packageDirectory.get().asFile
        val manifestInput = manifestFile.get().asFile
        requireBuild(manifestInput.isFile && !Files.isSymbolicLink(manifestInput.toPath())) {
            "package task must receive one regular manifest file"
        }
        val manifestBytes = manifestInput.readBytes()
        val manifestText = decodeUtf8Strict(manifestBytes)
        val manifest = parseStrict(manifestText)
        validateSchema(manifestText)
        val payloadFiles = collectPayloadFiles(root)
        val declarations = validateFileTable(manifest, root, payloadFiles)

        output.parentFile.mkdirs()
        try {
            ZipOutputStream(temporary.outputStream()).use { zip ->
                putEntry(zip, MANIFEST_PATH, manifestBytes)
                payloadFiles.sortedBy { it.relativeTo(root).invariantSeparatorsPath }.forEach { file ->
                    putEntry(zip, file.relativeTo(root).invariantSeparatorsPath, file)
                }
            }
            verifyProducedArchive(temporary, manifestBytes, declarations)
            replaceFile(temporary, output)
        } finally {
            Files.deleteIfExists(temporary.toPath())
        }
        logger.lifecycle("GLPLUGIN_V2_PACKAGE=PASS ARCHIVE={}", output.name)
    }

    private fun parseStrict(json: String): JsonNode = try {
        MAPPER.readTree(json) ?: fail("manifest.json must contain one JSON object")
    } catch (failure: Exception) {
        fail("manifest.json is not strict JSON: ${failure.message}", failure)
    }.also { requireBuild(it.isObject) { "manifest.json must be a JSON object" } }

    private fun decodeUtf8Strict(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (failure: Exception) {
        fail("manifest.json must be valid UTF-8", failure)
    }

    private fun validateSchema(json: String) {
        val schema = SchemaRegistry.withDialect(Dialects.getDraft202012())
            .getSchema(schemaFile.get().asFile.readText(Charsets.UTF_8), InputFormat.JSON)
        val errors = schema.validate(json, InputFormat.JSON)
        requireBuild(errors.isEmpty()) {
            "manifest.json does not match format-2 schema: ${errors.joinToString("; ")}"
        }
    }

    private fun collectPayloadFiles(root: File): List<File> {
        val canonicalRoot = root.canonicalFile.toPath()
        val files = ArrayList<File>()
        root.walkTopDown().onEnter { directory ->
            requireBuild(!Files.isSymbolicLink(directory.toPath())) {
                "package directory contains a symbolic link: ${directory.relativeTo(root).path}"
            }
            true
        }.forEach { candidate ->
            if (candidate == root || candidate == root.resolve(MANIFEST_PATH)) return@forEach
            requireBuild(!Files.isSymbolicLink(candidate.toPath())) {
                "package directory contains a symbolic link: ${candidate.relativeTo(root).path}"
            }
            if (candidate.isDirectory) return@forEach
            requireBuild(candidate.isFile) { "package directory contains a special node: ${candidate.path}" }
            requireBuild(candidate.canonicalFile.toPath().startsWith(canonicalRoot)) { "package entry escapes package directory" }
            validatePackagePath(candidate.relativeTo(root).invariantSeparatorsPath)
            files += candidate
        }
        return files
    }

    private fun validateFileTable(
        manifest: JsonNode,
        root: File,
        payloadFiles: List<File>,
    ): Map<String, FileDeclaration> {
        val declarations = linkedMapOf<String, FileDeclaration>()
        manifest.requiredArray("files").forEach { node ->
            val declaration = FileDeclaration(
                path = node.requiredText("path"),
                size = node.optionalLong("size"),
                sha256 = node.requiredText("sha256"),
            )
            validatePackagePath(declaration.path)
            requireBuild(declaration.path != MANIFEST_PATH) { "manifest.json must not appear in files[]" }
            requireBuild(declarations.put(declaration.path, declaration) == null) {
                "duplicate files[] path: ${declaration.path}"
            }
        }
        val actualPaths = payloadFiles.mapTo(linkedSetOf()) { it.relativeTo(root).invariantSeparatorsPath }
        requireBuild(actualPaths == declarations.keys) {
            "files[] must exactly cover package payload; declared=${declarations.keys} actual=$actualPaths"
        }
        payloadFiles.forEach { file ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            val declaration = declarations.getValue(path)
            val observed = digest(file)
            requireBuild(declaration.size == null || declaration.size == observed.size) { "payload size mismatch: $path" }
            requireBuild(declaration.sha256 == observed.sha256) { "payload SHA-256 mismatch: $path" }
        }
        return declarations
    }

    private fun verifyProducedArchive(
        archive: File,
        manifestBytes: ByteArray,
        declarations: Map<String, FileDeclaration>,
    ) {
        ZipFile(archive).use { zip ->
            val entries = zip.entries().asSequence().filterNot(ZipEntry::isDirectory).toList()
            requireBuild(entries.map(ZipEntry::getName).toSet() == declarations.keys + MANIFEST_PATH) {
                "produced ZIP entries differ from manifest files[]"
            }
            val archivedManifest = zip.getInputStream(zip.getEntry(MANIFEST_PATH)).use { it.readBytes() }
            requireBuild(archivedManifest.contentEquals(manifestBytes)) { "produced ZIP manifest differs from validated bytes" }
            entries.filterNot { it.name == MANIFEST_PATH }.forEach { entry ->
                val declaration = declarations.getValue(entry.name)
                val observed = zip.getInputStream(entry).use(::digest)
                requireBuild(declaration.size == null || declaration.size == observed.size) {
                    "produced ZIP size mismatch: ${entry.name}"
                }
                requireBuild(declaration.sha256 == observed.sha256) { "produced ZIP SHA-256 mismatch: ${entry.name}" }
            }
        }
    }

    private fun digest(file: File): ObservedContent = file.inputStream().use(::digest)

    private fun digest(input: java.io.InputStream): ObservedContent {
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count > 0) {
                digest.update(buffer, 0, count)
                size += count
            }
        }
        return ObservedContent(
            size,
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) },
        )
    }

    private fun validatePackagePath(path: String) {
        requireBuild(path.isNotEmpty() && !path.startsWith('/') && '\\' !in path) { "unsafe package path: $path" }
        requireBuild(path.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "unsafe package path: $path" }
    }

    private fun putEntry(zip: ZipOutputStream, path: String, file: File) {
        zip.putNextEntry(ZipEntry(path))
        file.inputStream().use { it.copyTo(zip, BUFFER_SIZE) }
        zip.closeEntry()
    }

    private fun putEntry(zip: ZipOutputStream, path: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun replaceFile(source: File, target: File) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun requireBuild(condition: Boolean, message: () -> String) {
        if (!condition) fail(message())
    }

    private fun fail(message: String, cause: Throwable? = null): Nothing = throw GradleException(message, cause)

    private data class FileDeclaration(val path: String, val size: Long?, val sha256: String)
    private data class ObservedContent(val size: Long, val sha256: String)

    private companion object {
        const val MANIFEST_PATH = "manifest.json"
        const val BUFFER_SIZE = 16 * 1024
        val MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
            .build()
    }
}

private fun JsonNode.requiredArray(field: String): JsonNode = get(field).also {
    if (it == null || !it.isArray) throw GradleException("$field must be an array")
}

private fun JsonNode.requiredText(field: String): String = get(field)?.takeIf(JsonNode::isTextual)?.textValue()
    ?: throw GradleException("$field must be a string")

private fun JsonNode.optionalLong(field: String): Long? = get(field)?.let { value ->
    value.takeIf(JsonNode::isIntegralNumber)?.longValue()
        ?: throw GradleException("$field must be an integer")
}
