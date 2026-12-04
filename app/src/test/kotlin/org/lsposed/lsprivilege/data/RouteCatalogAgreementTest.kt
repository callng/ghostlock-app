package org.lsposed.lsprivilege.data

import org.lsposed.lsprivilege.data.route.RouteKind
import org.lsposed.lsprivilege.domain.model.ProfileConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Cross-language agreement anchor: the canonical (token, wire) set. The native
 * `route_catalog_test` asserts the same list; drift on either side fails its
 * own test.
 */
class RouteCatalogAgreementTest {
    @Test
    fun tokensAndWiresMatchNative() {
        val expected = listOf(
            "tcp_zerocopy" to 1u,
            "select_stack" to 2u,
            "multicast_waiter" to 3u,
            "posix_timer_uaf" to 4u,
        )
        assertEquals(expected, RouteKind.values().map { it.token to it.wire })
        assertEquals(
            "ProfileConfig route whitelist must match RouteKind",
            RouteKind.values().map { it.token },
            ProfileConfig.Routes,
        )
    }
}
