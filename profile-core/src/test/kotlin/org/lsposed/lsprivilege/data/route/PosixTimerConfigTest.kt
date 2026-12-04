package org.lsposed.lsprivilege.data.route

import org.lsposed.lsprivilege.data.NativeProfileDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PosixTimerConfigTest {
    private val fields = linkedMapOf(
        "timer_create_low" to ULong.MAX_VALUE,
        "timer_alloc_size" to 0uL,
        "cred_alloc_size" to UInt.MAX_VALUE.toULong(),
        "task_alloc_size" to 4096uL,
        "copy_process_low" to (1uL shl 63),
        "panic_on_warn" to 0uL,
        "root_user" to 0x1000uL,
        "init_user_ns" to 0x2000uL,
        "init_ucounts" to 0x3000uL,
        "init_groups" to 0x4000uL,
    )
    private val allocationKeys = listOf("timer_alloc_size", "cred_alloc_size", "task_alloc_size")

    @Test
    fun `empty configuration omits every field`() {
        assertTrue(PosixTimerConfig.EMPTY.entries().isEmpty())
        assertEquals(PosixTimerConfig.EMPTY, PosixTimerConfig.from { null })
        assertEquals(PosixTimerConfig.EMPTY, RouteKind.POSIX_TIMER.emptyConfig())
    }

    @Test
    fun `profile paths and wire keys restore the same fields`() {
        val values = fields.mapKeys { "route.posix_timer_uaf.${it.key}" }.mapValues { it.value.toLong() }
        val fromProfile = PosixTimerConfig.from(values::get)
        var fromWire: RouteConfig = PosixTimerConfig.EMPTY
        for ((key, value) in fields) {
            fromWire = fromWire.apply(key, value)
        }
        assertEquals(fields.toList(), fromProfile.entries())
        assertEquals(fromProfile, fromWire)
        assertEquals(fromProfile, RouteKind.POSIX_TIMER.buildConfig(values::get))
        assertSame(fromProfile, fromProfile.apply("unknown_key", ULong.MAX_VALUE))
    }

    @Test
    fun `present zero is distinct from an absent field`() {
        val config = PosixTimerConfig.from { path ->
            if (path == "route.posix_timer_uaf.timer_alloc_size") 0L else null
        }
        assertEquals(listOf("timer_alloc_size" to 0uL), config.entries())
    }

    @Test
    fun `allocation sizes preserve UInt bounds`() {
        for (key in allocationKeys) {
            val config = PosixTimerConfig.EMPTY.apply(key, UInt.MAX_VALUE.toULong())
            assertEquals(listOf(key to UInt.MAX_VALUE.toULong()), config.entries())
        }
    }

    @Test
    fun `allocation sizes reject unsigned overflow on wire input`() {
        for (key in allocationKeys) {
            for (value in listOf(UInt.MAX_VALUE.toULong() + 1uL, ULong.MAX_VALUE)) {
                assertThrows(IllegalArgumentException::class.java) {
                    PosixTimerConfig.EMPTY.apply(key, value)
                }
            }
        }
    }

    @Test
    fun `allocation sizes reject negative and oversized profile values`() {
        for (key in allocationKeys) {
            for (value in listOf(-1L, UInt.MAX_VALUE.toLong() + 1L)) {
                assertThrows(IllegalArgumentException::class.java) {
                    PosixTimerConfig.from { path ->
                        if (path == "route.posix_timer_uaf.$key") value else null
                    }
                }
            }
        }
    }

    @Test
    fun `backend 3 and route 4 retain all fields through the binary document`() {
        val values = fields.mapKeys { "route.posix_timer_uaf.${it.key}" }.mapValues { it.value.toLong() }
        val original = NativeProfileDocument.from(
            release = "6.6.127-contract-test",
            route = "posix_timer_uaf",
            fallbackTo = null,
            backend = "cve_2026_98260",
            value = values::get,
        )
        val decoded = requireNotNull(NativeProfileDocument.fromBinary(original.toBinary()))
        assertEquals(3u, decoded.backendKind)
        assertEquals(4u, decoded.routeKind)
        assertEquals(fields.toList(), decoded.routeConfig.entries())
        assertEquals(original, decoded)
    }

    @Test
    fun `absent backend defaults once and unknown backend is rejected`() {
        val original = NativeProfileDocument.from("test", "posix_timer_uaf", null) { null }
        assertEquals(1u, original.backendKind)
        assertEquals(original, NativeProfileDocument.fromBinary(original.toBinary()))
        assertThrows(IllegalArgumentException::class.java) {
            NativeProfileDocument.from("test", "posix_timer_uaf", null, "unknown_backend") { null }
        }
    }
}
