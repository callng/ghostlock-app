package com.ghostlock.plugin.ui.v2

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.lang.reflect.Modifier
import java.util.jar.JarInputStream
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidAarBoundaryTest {
    @Test
    fun androidAarExportsExactlyTheApprovedPublicTypes() {
        val aar = File(requireNotNull(System.getProperty("ghostlock.plugin.ui.android.aar")))
        val publicTypes = ZipFile(aar).use { zip ->
            val classes = zip.getEntry("classes.jar")
            JarInputStream(zip.getInputStream(classes)).use { jar ->
                buildSet {
                    while (true) {
                        val entry = jar.nextJarEntry ?: break
                        if (!entry.name.startsWith("com/ghostlock/plugin/ui/v2/") ||
                            !entry.name.endsWith(".class")) continue
                        val bytes = jar.readBytes()
                        if (Modifier.isPublic(classAccess(bytes))) {
                            add(entry.name.substringAfterLast('/').removeSuffix(".class"))
                        }
                    }
                }
            }
        }
        assertEquals(APPROVED_PUBLIC_TYPE_NAMES, publicTypes)
    }

    private fun classAccess(bytes: ByteArray): Int = DataInputStream(ByteArrayInputStream(bytes)).use { input ->
        require(input.readInt() == 0xCAFEBABE.toInt())
        input.readUnsignedShort()
        input.readUnsignedShort()
        val count = input.readUnsignedShort()
        var index = 1
        while (index < count) {
            when (input.readUnsignedByte()) {
                1 -> input.skipBytes(input.readUnsignedShort())
                3, 4 -> input.skipBytes(4)
                5, 6 -> {
                    input.skipBytes(8)
                    index++
                }
                7, 8, 16, 19, 20 -> input.skipBytes(2)
                9, 10, 11, 12, 17, 18 -> input.skipBytes(4)
                15 -> input.skipBytes(3)
                else -> error("unsupported class constant-pool entry")
            }
            index++
        }
        input.readUnsignedShort()
    }
}
