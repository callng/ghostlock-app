package com.ghostlock.buildlogic.pluginpackage

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class GhostLockPluginPackagePluginTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun `executable thin package accepts ordered multidex and emits editable zip`() {
        val project = project("executable", executableManifest())
        val result = run(project, "verifyGlPluginPackage")

        assertEquals(TaskOutcome.SUCCESS, result.task(":packageGlPlugin")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/fixture.glplugin.zip")
        assertTrue(Files.isRegularFile(archive))
        val names = ZipFile(archive.toFile()).use { zip ->
            zip.entries().asSequence().filterNot(ZipEntry::isDirectory).map(ZipEntry::getName).toList()
        }
        assertEquals(
            listOf("manifest.json", "i18n/en.json", "runtime/classes.dex", "ui/classes.dex", "ui/classes2.dex"),
            names,
        )

        val original = Files.readAllBytes(archive)
        val repacked = repackInReverse(archive)
        assertNotEquals(original.toList(), repacked.toList())
        assertEquals(zipContents(original), zipContents(repacked))
    }

    @Test
    fun `universal data-only package assembles without executable payload`() {
        val project = project("data-only", dataOnlyManifest())
        val result = run(project, "packageGlPlugin")

        assertEquals(TaskOutcome.SUCCESS, result.task(":packageGlPlugin")?.outcome)
        ZipFile(project.resolve("build/outputs/glplugin/fixture.glplugin.zip").toFile()).use { zip ->
            assertEquals(setOf("manifest.json", "data/profile.json", "i18n/en.json"),
                zip.entries().asSequence().filterNot(ZipEntry::isDirectory).map(ZipEntry::getName).toSet())
        }
    }

    @Test
    fun `package validation rejects content and schema defects`() {
        val valid = executableManifest()
        val cases = linkedMapOf(
            "wrong-hash" to valid.replaceFirst(sha256("ui-1".encodeToByteArray()), "00".repeat(32)),
            "unknown-target" to valid.replaceFirst("\"architecture\":\"ARM64\"", "\"architecture\":\"PPC64\""),
        )
        cases.forEach { (name, manifest) ->
            val project = project(name, manifest)
            val result = runAndFail(project, "packageGlPlugin")
            assertTrue(result.output.contains("Execution failed for task ':packageGlPlugin'"), name)
            assertFalse(Files.exists(project.resolve("build/outputs/glplugin/fixture.glplugin.zip")), name)
        }
    }

    @Test
    fun `package validation rejects undeclared payload and duplicate JSON keys`() {
        val extraProject = project("extra", executableManifest())
        Files.writeString(extraProject.resolve("package/data/undeclared.txt"), "extra")
        assertTrue(runAndFail(extraProject, "packageGlPlugin").output.contains("files[] must exactly cover package payload"))

        val duplicateProject = project(
            "duplicate-json",
            executableManifest().replaceFirst("\"major\":2", "\"major\":2,\"major\":2"),
        )
        assertTrue(runAndFail(duplicateProject, "packageGlPlugin").output.contains("manifest.json is not strict JSON"))

        val malformedUtf8Project = project("malformed-utf8", executableManifest())
        Files.write(malformedUtf8Project.resolve("package/manifest.json"), byteArrayOf(0xc3.toByte(), 0x28))
        assertTrue(runAndFail(malformedUtf8Project, "packageGlPlugin").output.contains("manifest.json must be valid UTF-8"))
    }

    @Test
    fun `package validation rejects unsafe and missing paths`() {
        val valid = executableManifest()
        listOf("/ui/classes.dex", "../classes.dex", "ui\\\\classes.dex").forEachIndexed { index, unsafe ->
            val project = project("unsafe-$index", valid.replace("ui/classes.dex", unsafe))
            assertTrue(runAndFail(project, "packageGlPlugin").output.contains("does not match format-2 schema"))
        }

        val missing = project("missing", valid)
        Files.delete(missing.resolve("package/runtime/classes.dex"))
        assertTrue(runAndFail(missing, "packageGlPlugin").output.contains("files[] must exactly cover package payload"))
    }

    @Test
    fun `failed rebuild removes previously published archive`() {
        val project = project("stale-output", executableManifest())
        run(project, "packageGlPlugin")
        val archive = project.resolve("build/outputs/glplugin/fixture.glplugin.zip")
        assertTrue(Files.isRegularFile(archive))

        Files.writeString(
            project.resolve("package/manifest.json"),
            executableManifest().replaceFirst(sha256("ui-1".encodeToByteArray()), "00".repeat(32)),
        )
        runAndFail(project, "packageGlPlugin")
        assertFalse(Files.exists(archive))
    }

    @Test
    fun `consumer build reuses configuration cache`() {
        val project = project("configuration-cache", executableManifest())
        run(project, "packageGlPlugin", "--configuration-cache")
        val second = run(project, "packageGlPlugin", "--configuration-cache")
        assertTrue(second.output.contains("Reusing configuration cache"))
    }

    private fun project(name: String, manifest: String): Path {
        val project = temporaryDirectory.resolve(name)
        Files.createDirectories(project.resolve("package/ui"))
        Files.createDirectories(project.resolve("package/runtime"))
        Files.createDirectories(project.resolve("package/data"))
        Files.createDirectories(project.resolve("package/i18n"))
        Files.writeString(project.resolve("settings.gradle.kts"), "rootProject.name = \"fixture\"\n")
        val schema = Path.of(requireNotNull(System.getProperty("ghostlock.repository.root")))
            .resolve("tools/engineering/openspec/changes/plugin-sdk-v2-exact-design/schemas/plugin-package-v2.schema.json")
        Files.writeString(
            project.resolve("build.gradle.kts"),
            """
                plugins { id("com.ghostlock.plugin-package") }
                ghostlockPluginPackage {
                    packageDirectory.set(layout.projectDirectory.dir("package"))
                    schemaFile.set(file("${schema.toString().replace("\\", "\\\\")}"))
                }
            """.trimIndent(),
        )
        Files.writeString(project.resolve("package/manifest.json"), manifest)
        if (manifest.contains("ui/classes.dex")) {
            Files.writeString(project.resolve("package/ui/classes.dex"), "ui-1")
            Files.writeString(project.resolve("package/ui/classes2.dex"), "ui-2")
            Files.writeString(project.resolve("package/runtime/classes.dex"), "runtime")
        }
        Files.writeString(project.resolve("package/i18n/en.json"), "{}")
        if (manifest.contains("data/profile.json")) Files.writeString(project.resolve("package/data/profile.json"), "{}")
        return project
    }

    private fun run(project: Path, task: String, vararg arguments: String) = GradleRunner.create()
        .withProjectDir(project.toFile())
        .withPluginClasspath()
        .withArguments(listOf(task, "--stacktrace") + arguments)
        .build()

    private fun runAndFail(project: Path, task: String) = GradleRunner.create()
        .withProjectDir(project.toFile())
        .withPluginClasspath()
        .withArguments(task, "--stacktrace")
        .buildAndFail()

    private fun executableManifest(): String {
        val files = listOf(
            file("ui/classes.dex", "ui-1"),
            file("ui/classes2.dex", "ui-2"),
            file("runtime/classes.dex", "runtime"),
            file("i18n/en.json", "{}"),
        ).joinToString(",")
        return """
            {"format":{"major":2,"minor":0},"package":{"publisherId":"dev.ghostlock","packageId":"fixture","versionCode":1,"versionName":"Fixture","variant":"android-arm64"},"target":{"platform":"ANDROID","architecture":"ARM64","abi":"arm64-v8a","minimumPlatformVersion":31,"dataOnly":false},"api":{"runtime":{"major":2,"builtAgainstMinor":0,"minimumHostMinor":0},"ui":{"major":2,"builtAgainstMinor":0,"minimumHostMinor":0}},"files":[$files],"payloads":{"ui":{"code":["ui/classes.dex","ui/classes2.dex"]},"runtime":{"code":["runtime/classes.dex"],"nativeLibraries":[]}},"resources":[],"i18n":{"namespace":"dev.ghostlock.fixture","defaultLocale":"en","bundles":[{"locale":"en","path":"i18n/en.json"}]},"components":[{"kind":"BACKEND","id":"backend","uiEntryClass":"dev.ghostlock.FixtureUi","runtimeEntryClass":"dev.ghostlock.FixtureRuntime","resources":[],"dependencies":[],"exports":[],"hostOperations":[],"backendKey":"ghostlock.fixture","selectionPolicy":"SELECTABLE","executionDomains":["APP"],"abortPolicy":"COOPERATIVE","providerSlots":[]}]}
        """.trimIndent()
    }

    private fun dataOnlyManifest(): String {
        val files = listOf(file("data/profile.json", "{}"), file("i18n/en.json", "{}")).joinToString(",")
        return """
            {"format":{"major":2,"minor":0},"package":{"publisherId":"dev.ghostlock","packageId":"fixture","versionCode":1,"versionName":"Fixture","variant":"universal"},"target":{"platform":"UNIVERSAL","architecture":"UNIVERSAL","abi":"universal","minimumPlatformVersion":0,"dataOnly":true},"api":{"runtime":{"major":2,"builtAgainstMinor":0,"minimumHostMinor":0},"ui":{"major":2,"builtAgainstMinor":0,"minimumHostMinor":0}},"files":[$files],"payloads":{},"resources":[{"id":"profile","kind":"DOCUMENT","path":"data/profile.json","schemaId":"ghostlock.profile","schemaVersion":{"major":1,"minor":0},"executable":false}],"i18n":{"namespace":"dev.ghostlock.fixture","defaultLocale":"en","bundles":[{"locale":"en","path":"i18n/en.json"}]},"components":[{"kind":"TOOL","id":"profiles","resources":["profile"],"dependencies":[],"exports":[],"staticExports":[{"id":"profiles","contractId":"ghostlock.profiles","contractVersion":{"major":1,"minor":0},"outputs":[{"outputId":"profile","resourceId":"profile"}]}],"hostOperations":[],"jobs":[]}]}
        """.trimIndent()
    }

    private fun file(path: String, text: String): String {
        val bytes = text.encodeToByteArray()
        return "{\"path\":\"$path\",\"sha256\":\"${sha256(bytes)}\",\"size\":${bytes.size}}"
    }

    private fun repackInReverse(archive: Path): ByteArray {
        val entries = ZipFile(archive.toFile()).use { zip ->
            zip.entries().asSequence().filterNot(ZipEntry::isDirectory)
                .map { entry -> entry.name to zip.getInputStream(entry).readBytes() }.toList().reversed()
        }
        return ByteArrayOutputStream().use { bytes ->
            ZipOutputStream(bytes).use { zip ->
                zip.setComment("user-repacked")
                entries.forEach { (name, content) ->
                    zip.putNextEntry(ZipEntry(name).also { it.time = 1_234_000L })
                    zip.write(content)
                    zip.closeEntry()
                }
            }
            bytes.toByteArray()
        }
    }

    private fun zipContents(archive: ByteArray): Map<String, List<Byte>> {
        val temp = Files.createTempFile(temporaryDirectory, "archive", ".zip")
        Files.write(temp, archive)
        return ZipFile(temp.toFile()).use { zip ->
            zip.entries().asSequence().filterNot(ZipEntry::isDirectory)
                .associate { entry -> entry.name to zip.getInputStream(entry).readBytes().toList() }
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
