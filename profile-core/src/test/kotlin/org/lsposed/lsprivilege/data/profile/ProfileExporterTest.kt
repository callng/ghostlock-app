package org.lsposed.lsprivilege.data.profile

import org.lsposed.lsprivilege.data.NativeProfileDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProfileExporterTest {
    private val src = File("/repo/app/src/main/assets/kernel_profiles")
    private val expected = File("/repo/build/kernel-profiles")

    @Test
    fun `accepts the configured export dir`() {
        ProfileExporter.validateOutputDir(src, expected, expected)
    }

    @Test
    fun `rejects an unrelated build dir outside the project`() {
        val outside = File("/private/tmp/build/user-data")
        assertThrows(IllegalArgumentException::class.java) {
            ProfileExporter.validateOutputDir(src, outside, expected)
        }
    }

    @Test
    fun `rejects the source tree`() {
        val inSource = File("/repo/app/src/main/assets")
        assertThrows(IllegalArgumentException::class.java) {
            ProfileExporter.validateOutputDir(src, inSource, inSource)
        }
    }

    @Test
    fun `rejects the profiles dir itself`() {
        assertThrows(IllegalArgumentException::class.java) {
            ProfileExporter.validateOutputDir(src, src, src)
        }
    }

    @Test
    fun `exports the selected backend and posix timer branch from HOCON`() {
        val root = Files.createTempDirectory("profile-exporter-backend").toFile()
        try {
            val profiles = root.resolve("profiles").apply { mkdirs() }
            val output = root.resolve("build/kernel-profiles")
            profiles.resolve("index.conf").writeText(
                "profiles = [{ release = test, file = test.conf }]",
            )
            profiles.resolve("test.conf").writeText(
                """
                release = test
                kernel_major = 6
                backend = cve_2026_98260
                route.posix_timer_uaf.timer_alloc_size = 256
                task_struct {
                    prio = 1, normal_prio = 1, sched_task_group = 1, pi_lock = 1
                    pi_waiters = 1, pi_top_task = 1, pi_blocked_on = 1, pid = 1
                    tgid = 1, atomic_flags = 1, real_cred = 1, cred = 1
                    comm = 1, tasks = 1, seccomp = 1
                }
                cred { copy_size = 136, caps_count = 5 }
                offset { init_task = 1, init_cred = 1, root_task_group = 1, selinux_enforcing = 1 }
                """.trimIndent(),
            )
            ProfileExporter.main(arrayOf(profiles.path, output.path, output.path))
            val document = requireNotNull(
                NativeProfileDocument.fromBinary(output.resolve("test.bin").readBytes()),
            )
            assertEquals(3u, document.backendKind)
            assertEquals(4u, document.routeKind)
            assertEquals(listOf("timer_alloc_size" to 256uL), document.routeConfig.entries())
        } finally {
            root.deleteRecursively()
        }
    }
}
