package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ConfigurationRecordId
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationTypeId
import kotlin.test.Test
import kotlin.test.assertFailsWith

class RunConfigurationReadinessContractTest {
    @Test
    fun `only exact available ready record can enter a run`() {
        stored().requireRunEligible(ref)

        assertFailsWith<IllegalArgumentException> {
            stored(recordState = "DRAFT").requireRunEligible(ref)
        }
        assertFailsWith<IllegalArgumentException> {
            stored(available = false).requireRunEligible(ref)
        }
        assertFailsWith<IllegalArgumentException> {
            stored(deleted = true).requireRunEligible(ref)
        }
        assertFailsWith<IllegalArgumentException> {
            stored(revision = 2).requireRunEligible(ref)
        }
    }

    private fun stored(
        deleted: Boolean = false,
        recordState: String = "READY",
        available: Boolean = true,
        revision: Long = 1,
    ) = StoredConfiguration(
        recordId = "record",
        ownerPluginId = "fixture.sdk",
        typeLocalId = "profile",
        payloadDigest = DIGEST,
        displayName = "Profile",
        originKind = "created",
        deleted = deleted,
        revision = revision,
        recordState = recordState,
        available = available,
    )

    private companion object {
        val DIGEST = "a".repeat(64)
        val ref = ConfigurationRef<Any>(
            ConfigurationRecordId("record"),
            ConfigurationTypeId("fixture.sdk", "profile"),
            DIGEST,
            1,
        )
    }
}
