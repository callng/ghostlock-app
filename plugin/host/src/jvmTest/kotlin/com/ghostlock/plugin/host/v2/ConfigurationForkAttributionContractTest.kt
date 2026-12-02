package com.ghostlock.plugin.host.v2

import com.ghostlock.plugin.api.v2.ConfigurationCommitResult
import com.ghostlock.plugin.api.v2.ConfigurationDocument
import com.ghostlock.plugin.api.v2.ConfigurationPublication
import com.ghostlock.plugin.api.v2.ConfigurationRecordId
import com.ghostlock.plugin.api.v2.ConfigurationRecordState
import com.ghostlock.plugin.api.v2.ConfigurationRef
import com.ghostlock.plugin.api.v2.ConfigurationStorage
import com.ghostlock.plugin.api.v2.ConfigurationStorageResult
import com.ghostlock.plugin.api.v2.ConfigurationStorageStage
import com.ghostlock.plugin.api.v2.ConfigurationTypeId
import com.ghostlock.plugin.api.v2.ConfigurationVerification
import com.ghostlock.plugin.api.v2.FrozenConfigurationSnapshot
import com.ghostlock.plugin.api.v2.HostConfigurationAttribution
import com.ghostlock.plugin.api.v2.ConfigurationOrigin
import com.ghostlock.plugin.api.v2.ConfigurationRepository
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ConfigurationForkAttributionContractTest {
    @Test
    fun `Host fork attribution is passed to type owner and published with staged metadata`() = runBlocking {
        val storage = RecordingStorage()
        val sourceRef = ConfigurationRef<Document>(
            ConfigurationRecordId("source"),
            ConfigurationTypeId("fixture.sdk", "profile"),
            "a".repeat(64),
            1,
        )
        val repository = Proxy.newProxyInstance(
            ConfigurationRepository::class.java.classLoader,
            arrayOf(ConfigurationRepository::class.java),
        ) { _, method, arguments ->
            if (method.name != "fork") return@newProxyInstance null
            val ref = arguments!![0] as ConfigurationRef<*>
            val attribution = arguments[1] as HostConfigurationAttribution
            val stage = storage.stage(ref.typeId, ref)
            val bytes = "same document bytes".encodeToByteArray()
            stage.sink.write(bytes, 0, bytes.size)
            val publication = ConfigurationPublication(
                previous = ref,
                displayName = "Fork",
                target = null,
                state = ConfigurationRecordState.READY,
                origin = attribution.origin,
                available = true,
                verification = ConfigurationVerification.VERIFIED,
                repositoryMetadata = null,
            )
            val published = runBlocking { stage.commit(publication) } as ConfigurationStorageResult.Published
            ConfigurationCommitResult.Committed(
                published.ref as ConfigurationRef<Document>,
                emptyList(),
                publication.verification,
            )
        } as ConfigurationRepository<Document>

        val result = repository.forkAsHost(sourceRef)

        assertIs<ConfigurationCommitResult.Committed<*>>(result)
        assertEquals(ConfigurationOrigin.UserFork(sourceRef.recordId), storage.publication?.origin)
        assertEquals(sourceRef, storage.publication?.previous)
        assertEquals("same document bytes", storage.stagedBytes?.decodeToString())
    }

    private class RecordingStorage : ConfigurationStorage {
        var publication: ConfigurationPublication? = null
        var stagedBytes: ByteArray? = null

        override suspend fun read(ref: ConfigurationRef<*>): FrozenConfigurationSnapshot? = null

        override fun stage(typeId: ConfigurationTypeId, previous: ConfigurationRef<*>?): ConfigurationStorageStage =
            object : ConfigurationStorageStage {
                private val output = ByteArrayOutputStream()
                override val sink = com.ghostlock.plugin.api.v2.ConfigurationBytesSink { bytes, offset, length ->
                    output.write(bytes, offset, length)
                }

                override suspend fun commit(publication: ConfigurationPublication): ConfigurationStorageResult {
                    this@RecordingStorage.publication = publication
                    stagedBytes = output.toByteArray()
                    val source = requireNotNull(publication.previous)
                    return ConfigurationStorageResult.Published(
                        ConfigurationRef<Document>(
                            ConfigurationRecordId("fork"), typeId, source.payloadDigest, source.revision + 1,
                        ),
                    )
                }

                override fun close() = Unit
            }

        override suspend fun remove(ref: ConfigurationRef<*>): Boolean = false
    }

    private data class Document(val value: String) : ConfigurationDocument
}
