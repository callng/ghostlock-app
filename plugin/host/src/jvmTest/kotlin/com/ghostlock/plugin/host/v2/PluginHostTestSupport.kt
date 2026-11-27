package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.core.v2.ArchitectureModel
import com.ghostlock.plugin.core.v2.PlatformModel
import com.ghostlock.plugin.testkit.v2.PluginPackageFixture
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal val ANDROID_ARM64_HOST = HostCompatibility(
    platform = PlatformModel.ANDROID,
    architecture = ArchitectureModel.ARM64,
    platformVersion = 35,
    hostApiMajor = 2,
    hostApiMinor = 0,
)

internal fun PluginPackageFixture.writeTo(path: Path): Path {
    Files.write(path, archiveBytes())
    return path
}

internal fun dataPluginArchive(
    path: Path,
    id: String,
    versionCode: Long = 1,
    mainDependencies: String = "",
    optionalDependency: String? = null,
    mainMinimumPlatformVersion: Int? = null,
    optionalMinimumPlatformVersion: Int? = null,
): Path {
    val dependencyArray = if (mainDependencies.isEmpty()) "[]" else "[$mainDependencies]"
    val content = optionalDependency?.let {
        val target = optionalMinimumPlatformVersion?.let { minimum ->
            "\"target\":{\"platform\":\"ANDROID\",\"architecture\":\"ARM64\",\"minimumPlatformVersion\":$minimum},"
        } ?: ""
        """{"id":"optional","loading":"OPTIONAL",$target"dependencies":[$it],"codeRoots":[],"extensionPoints":[],"extensions":[],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]}"""
    } ?: ""
    val mainTarget = mainMinimumPlatformVersion?.let { minimum ->
        "\"target\":{\"platform\":\"ANDROID\",\"architecture\":\"ARM64\",\"minimumPlatformVersion\":$minimum},"
    } ?: ""
    val manifest = """
        {"format":{"major":2,"minor":0},"plugin":{"id":"$id","versionCode":$versionCode,"versionName":"$versionCode"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":[],"main":{"id":"main","loading":"REQUIRED",$mainTarget"dependencies":$dependencyArray,"codeRoots":[],"extensionPoints":[],"extensions":[],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[$content]}
    """.trimIndent()
    ZipOutputStream(Files.newOutputStream(path)).use { zip ->
        zip.putNextEntry(ZipEntry("manifest.json"))
        zip.write(manifest.encodeToByteArray())
        zip.closeEntry()
    }
    return path
}

internal fun dependency(pluginId: String, moduleId: String? = null, min: Long = 1, max: Long? = null): String =
    buildString {
        append("{\"pluginId\":\"")
        append(pluginId)
        append('"')
        moduleId?.let {
            append(",\"moduleId\":\"")
            append(it)
            append('"')
        }
        append(",\"version\":{\"minVersionCode\":")
        append(min)
        max?.let {
            append(",\"maxVersionCode\":")
            append(it)
        }
        append("}}")
    }

internal fun selection(installed: InstalledPluginPackage, source: PluginSelectionSource = PluginSelectionSource.EXTERNAL) =
    PluginSelection(installed.identity.pluginId, installed.identity, null, source)
