package com.ghostlock.plugin.testkit.v2

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginPackageFixture internal constructor(private val manifestJson: String) {
    fun archiveBytes(): ByteArray = ByteArrayOutputStream().also { output ->
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestJson.encodeToByteArray())
            zip.closeEntry()
        }
    }.toByteArray()
}

object PluginPackageFixtures {
    /** A minimal format-v2 package for loader and persisted-selection tests. */
    fun validPackageArchive(): PluginPackageFixture = PluginPackageFixture(
        """
        {"format":{"major":2,"minor":0},"plugin":{"id":"dev.ghostlock.fixture","versionCode":1,"versionName":"Fixture"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":[],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":[],"extensionPoints":[],"extensions":[],"services":[],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent(),
    )
}
