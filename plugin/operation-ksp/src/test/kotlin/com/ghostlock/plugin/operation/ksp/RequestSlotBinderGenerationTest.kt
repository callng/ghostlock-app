package com.ghostlock.plugin.operation.ksp

import java.nio.file.Files
import java.nio.file.Path
import org.gradle.testkit.runner.GradleRunner
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class RequestSlotBinderGenerationTest {
    @TempDir
    lateinit var project: Path

    @Test
    fun `generated descriptor and binder bind exact slots and hydrate only derived documents`() {
        val apiJar = Path.of(requireNotNull(System.getProperty("ghostlock.plugin.api.jar")))
        val processorJar = Path.of(requireNotNull(System.getProperty("ghostlock.operation.processor.jar")))
        Files.copy(apiJar, project.resolve("plugin-api.jar"))
        Files.copy(processorJar, project.resolve("operation-ksp.jar"))
        write("settings.gradle.kts", """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
            dependencyResolutionManagement { repositories { mavenCentral() } }
            rootProject.name = "request-slot-contract"
        """)
        write("build.gradle.kts", """
            plugins {
                application
                id("org.jetbrains.kotlin.jvm") version "2.4.20"
                id("org.jetbrains.kotlin.plugin.serialization") version "2.4.20"
                id("com.google.devtools.ksp") version "2.3.14"
            }
            application { mainClass.set("fixture.ContractCheckKt") }
            repositories { mavenCentral() }
            dependencies {
                implementation(files("plugin-api.jar"))
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                ksp(files("operation-ksp.jar"))
            }
            ksp {
                arg("ghostlock.pluginId", "fixture.sdk")
                arg("ghostlock.moduleId", "main")
            }
        """)
        write("src/main/kotlin/fixture/AttackOperations.kt", """
            package fixture

            import com.ghostlock.plugin.api.v2.*
            import kotlinx.serialization.Serializable

            @Serializable
            data class Profile(val name: String) : ConfigurationDocument

            @Serializable
            data class ProfileSelection(
                val ref: ConfigurationRef<Profile>,
                @RunDocument(fromRef = "ref") val document: Profile?,
            )

            @Serializable
            data class AttackRequest(
                @RequestSlot("profile") val profile: ConfigurationRef<Profile>,
                @RunDocument(fromRef = "profile") val document: Profile?,
                val profiles: List<ProfileSelection>,
                val profilesByName: Map<String, ProfileSelection>,
            )

            @GhostLockOperationSurface(localId = "attack", displayNameKey = "attack.title")
            interface AttackOperations {
                @GhostLockOperation(
                    localId = "run",
                    displayNameKey = "attack.run",
                    domains = [ExecutionDomain.HOST],
                )
                suspend fun run(request: AttackRequest): OperationOutcome<Profile>
            }
        """)
        write("src/main/kotlin/fixture/ContractCheck.kt", """
            package fixture

            import com.ghostlock.plugin.api.v2.*
            import kotlinx.coroutines.runBlocking
            import java.security.MessageDigest

            fun main() = runBlocking {
                val operation = OperationRef(OperationSurfaceId("fixture.sdk", "attack"), OperationId("run"))
                val encoder = AttackOperationsGhostLockOperationRequestEncoder()
                val sourceSession = object : ConfigurationSource<Profile> {
                    override suspend fun produce(): SourceResult<Profile> = SourceResult.Complete(
                        Profile("source profile"), emptyList(),
                    )
                    override fun close() = Unit
                }
                val sourceResult = sourceSession.produce()
                val storage = MemoryStorage()
                val repository = FakeTypeOwnerRepository(storage)
                val committedRef = when (sourceResult) {
                    is SourceResult.Complete -> repository.create(
                        sourceResult.value,
                        HostConfigurationAttribution(ConfigurationOrigin.Provider(sourceRef)),
                    )
                    else -> error("source did not complete")
                }
                val selectedInputs = mapOf(RequestSlotId("profile") to SelectedSourceInput.Configuration(committedRef))
                val request = object : ConsumerInputAssembler<AttackRequest> {
                    override fun build(sources: Map<RequestSlotId, SelectedSourceInput>, options: ConsumerOptions): AttackRequest {
                        val selected = sources.getValue(RequestSlotId("profile")) as SelectedSourceInput.Configuration
                        val nested = ProfileSelection(selected.ref as ConfigurationRef<Profile>, null)
                        return AttackRequest(selected.ref as ConfigurationRef<Profile>, null, listOf(nested), mapOf("primary" to nested))
                    }
                }.build(selectedInputs, object : ConsumerOptions {})
                val forgedNestedDocument = request.copy(
                    profiles = listOf(request.profiles.single().copy(document = Profile("caller supplied"))),
                )
                check(runCatching { encoder.encode(operation, forgedNestedDocument) }.isFailure)
                val encoded = encoder.encode(operation, request)
                check(encoded.configurationRefs == listOf(committedRef, committedRef, committedRef))
                check(encoder.descriptor.operations.single().requestSlots.single().id == "profile")

                val resources = object : RunResources {
                    override val executionDomain = ExecutionDomain.HOST
                    override fun checkConfiguration(ref: ConfigurationRef<*>, expectedValueType: PluginTypeId): FrozenRefStatus {
                        val frozen = storage.frozen(ref) ?: return FrozenRefStatus.MISSING
                        if (frozen.ref != ref) return FrozenRefStatus.REVISION_MISMATCH
                        if (expectedValueType != PluginTypeId("fixture.sdk", "main", "fixture.Profile")) {
                            return FrozenRefStatus.TYPE_MISMATCH
                        }
                        return FrozenRefStatus.MATCH
                    }
                    override fun checkArtifact(ref: ArtifactRef) = FrozenRefStatus.MATCH
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ConfigurationDocument> configuration(ref: ConfigurationRef<T>): T {
                        val frozen = requireNotNull(storage.frozen(ref))
                        return Profile(frozen.bytes.decodeToString()) as T
                    }
                    override fun artifact(ref: ArtifactRef): RunArtifact = error("not used")
                }
                check(requireNotNull(storage.publication).origin == ConfigurationOrigin.Provider(sourceRef))
                var dispatched: AttackRequest? = null
                val dispatcher = AttackOperationsGhostLockOperationDispatcher(resources) {
                    object : AttackOperations {
                        override suspend fun run(request: AttackRequest): OperationOutcome<Profile> {
                            dispatched = request
                            return OperationOutcome.Completed(requireNotNull(request.document), ExternalEffectState.NONE)
                        }
                    }
                }
                val runResult = dispatcher.invoke(OperationCall(operation, encoded.value))
                check(runResult is OperationOutcome.Completed)
                check(dispatched?.document?.name == "source profile")
                check(dispatched?.profiles?.single()?.document?.name == "source profile")
                check(dispatched?.profilesByName?.getValue("primary")?.document?.name == "source profile")
            }

            private val sourceRef = ExactExtensionRef(
                PluginIdentity(
                    "fixture.sdk", 1,
                    PluginRuntimeTarget(PluginPlatform.ANDROID, PluginArchitecture.ARM64, 31),
                    "0".repeat(64),
                ),
                "main", "ghostlock.configurationSource", "interactive",
            )

            private class FakeTypeOwnerRepository(private val storage: MemoryStorage) {
                suspend fun create(
                    document: Profile,
                    attribution: HostConfigurationAttribution,
                ): ConfigurationRef<Profile> {
                    val stage = storage.stage(ConfigurationTypeId("fixture.sdk", "profile"), null)
                    val bytes = document.name.encodeToByteArray()
                    stage.sink.write(bytes, 0, bytes.size)
                    val result = stage.commit(ConfigurationPublication(
                        previous = null,
                        displayName = document.name,
                        target = null,
                        state = ConfigurationRecordState.READY,
                        origin = attribution.origin,
                        available = true,
                        verification = ConfigurationVerification.UNVERIFIED,
                        repositoryMetadata = null,
                    ))
                    return (result as ConfigurationStorageResult.Published).ref as ConfigurationRef<Profile>
                }
            }

            private class MemoryStorage : ConfigurationStorage {
                var publication: ConfigurationPublication? = null
                private var snapshot: FrozenConfigurationSnapshot? = null

                fun frozen(ref: ConfigurationRef<*>): FrozenConfigurationSnapshot? = snapshot?.takeIf { it.ref == ref }

                override suspend fun read(ref: ConfigurationRef<*>): FrozenConfigurationSnapshot? =
                    frozen(ref)

                override fun stage(typeId: ConfigurationTypeId, previous: ConfigurationRef<*>?): ConfigurationStorageStage =
                    object : ConfigurationStorageStage {
                        private val output = java.io.ByteArrayOutputStream()
                        override val sink = ConfigurationBytesSink { bytes, offset, length ->
                            output.write(bytes, offset, length)
                        }
                        override suspend fun commit(publication: ConfigurationPublication): ConfigurationStorageResult {
                            this@MemoryStorage.publication = publication
                            val bytes = output.toByteArray()
                            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
                                .joinToString("") { "%02x".format(it) }
                            val ref = ConfigurationRef<Profile>(ConfigurationRecordId("profile-record"), typeId, digest, 1)
                            snapshot = FrozenConfigurationSnapshot(ref, bytes)
                            return ConfigurationStorageResult.Published(ref)
                        }
                        override fun close() = Unit
                    }

                override suspend fun remove(ref: ConfigurationRef<*>): Boolean = false
            }
        """)

        val result = GradleRunner.create()
            .withProjectDir(project.toFile())
            .withArguments("run", "--stacktrace", "--no-configuration-cache")
            .withEnvironment(System.getenv() + ("GRADLE_USER_HOME" to Path.of(System.getProperty("user.home"), ".gradle").toString()))
            .build()
        assertEquals(org.gradle.testkit.runner.TaskOutcome.SUCCESS, result.task(":kspKotlin")?.outcome)
        assertEquals(org.gradle.testkit.runner.TaskOutcome.SUCCESS, result.task(":run")?.outcome)

        val generatedRoot = project.resolve("build/generated/ksp/main/kotlin/fixture")
        val generatedSource = Files.readString(generatedRoot.resolve("AttackOperationsGhostLockOperationGenerated.kt"))
        assertTrue(generatedSource.contains("value.`profiles`.map { hydrateItem -> fixture.ProfileSelection"))
        assertTrue(generatedSource.contains("value.`profilesByName`.mapValues { (_, hydrateItem) -> fixture.ProfileSelection"))
        assertTrue(generatedSource.contains("RequestSlotDescriptor(\"profile\", true"))
        assertTrue(generatedSource.contains("resources.configuration(hydrateItem.`ref`)"))
        assertTrue(generatedSource.contains("serviceProvider().`run`(hydrated)"))

        val descriptor = Files.readString(
            project.resolve("build/generated/ksp/main/resources/META-INF/ghostlock/operation-descriptors/fixture.sdk_main_attack.json"),
        )
        assertTrue(descriptor.contains("\"operations\":["))
    }

    private fun write(relative: String, contents: String) {
        val path = project.resolve(relative)
        Files.createDirectories(path.parent)
        Files.writeString(path, contents.trimIndent() + "\n")
    }
}
