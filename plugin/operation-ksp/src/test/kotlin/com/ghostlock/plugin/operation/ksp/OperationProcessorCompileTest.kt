package com.ghostlock.plugin.operation.ksp

import com.ghostlock.plugin.core.v2.OperationTypeModel
import com.ghostlock.plugin.core.v2.PluginMetadataCodecV2
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class OperationProcessorCompileTest {
    @TempDir
    lateinit var temporaryDirectory: Path

    @Test
    fun `valid surface generates compiling dispatcher guard and fragment`() {
        val project = fixture("valid", validSurface(), runtimeTest())
        val result = run(project, "test")

        assertEquals(TaskOutcome.SUCCESS, result.task(":test")?.outcome)
        val generated = Files.walk(project.resolve("build/generated/ksp"))
            .use { paths -> paths.filter(Files::isRegularFile).toList() }
        assertTrue(generated.any { it.fileName.toString() == "NativeOperationsGhostLockOperationGenerated.kt" })
        val jsonFiles = generated.filter { it.fileName.toString().endsWith(".json") }
        assertEquals(2, jsonFiles.size)
        val fragment = jsonFiles.single { it.toString().contains("ghostlock/operations") }.readText()
        val fragmentObject = Json.parseToJsonElement(fragment).jsonObject
        assertEquals("\"ghostlock.operationSurface\"", fragmentObject.getValue("point").toString())
        assertEquals("\"native\"", fragmentObject.getValue("id").toString())
        assertEquals(
            setOf("surfaceId", "serviceInterface", "dispatcherClass", "requestEncoderClass", "descriptorResource"),
            fragmentObject.getValue("properties").jsonObject.keys,
        )
        val properties = fragmentObject.getValue("properties").jsonObject
        assertEquals(
            "\"META-INF/ghostlock/operation-descriptors/dev.fixture_main_native.json\"",
            properties.getValue("descriptorResource").toString(),
        )
        assertEquals(
            "\"fixture.NativeOperationsGhostLockOperationRequestEncoder\"",
            properties.getValue("requestEncoderClass").toString(),
        )
        assertTrue("pluginId" !in fragmentObject)
        assertTrue("moduleId" !in fragmentObject)
        val descriptor = jsonFiles.single { it.toString().contains("operation-descriptors") }.readText()
        val descriptorObject = Json.parseToJsonElement(descriptor).jsonObject
        assertEquals(setOf("id", "displayNameKey", "serviceInterface", "operations"), descriptorObject.keys)
        assertEquals(properties.getValue("surfaceId"), descriptorObject.getValue("id"))
        assertEquals(properties.getValue("serviceInterface"), descriptorObject.getValue("serviceInterface"))
        assertTrue(descriptor.contains("\"kind\":\"STRING_MAP\""))
        assertTrue(descriptor.contains("\"builtin\":\"UINT64\""))
    }

    @Test
    fun `JVM convention generates merges and invalidates archive before KSP failure`() {
        val project = conventionFixture("convention-jvm", multiplatform = false)
        val result = run(project, "packageGlPlugin")

        assertEquals(TaskOutcome.SUCCESS, result.task(":kspKotlin")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":mergeGhostLockOperationFragments")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/convention-jvm.glplugin.zip")
        val manifest = ZipFile(archive.toFile()).use { zip ->
            zip.getInputStream(zip.getEntry("manifest.json")).readBytes().decodeToString()
        }
        assertTrue(manifest.contains("\"point\":\"ghostlock.operationSurface\""))

        val source = project.resolve("src/main/kotlin/fixture/Operations.kt")
        Files.writeString(source, validSurface().replace("suspend fun attack", "fun attack"))
        val failure = runAndFail(project, "packageGlPlugin")
        assertTrue(failure.output.contains("must be suspend"), failure.output)
        assertFalse(Files.exists(archive))
        assertFalse(Files.exists(project.resolve("build/generated/ghostlock/manifest.json")))
    }

    @Test
    fun `KSP package and core admission share canonical identifier boundary`() {
        val boundaryId = "A" + "x".repeat(127)
        val source = validSurface()
            .replace("@GhostLockOperation(\"attack\"", "@GhostLockOperation(\"$boundaryId\"")
            .replace(
                "[ExecutionDomain.HOST, ExecutionDomain.SHIZUKU_SHELL]",
                "[ExecutionDomain.HOST]",
            )
        val project = conventionFixture(
            "convention-core-admission",
            multiplatform = false,
            source = source,
            manifest = operationManifest(boundaryId),
        )
        run(project, "packageGlPlugin")

        val archive = project.resolve("build/outputs/glplugin/convention-core-admission.glplugin.zip")
        val manifest = ZipFile(archive.toFile()).use { zip ->
            zip.getInputStream(zip.getEntry("manifest.json")).readBytes().decodeToString()
        }
        val descriptor = Files.walk(project.resolve("build/generated/ksp"))
            .use { paths ->
                paths.filter { path ->
                    Files.isRegularFile(path) && path.toString().contains("operation-descriptors")
                }.toList().single().toFile().readBytes()
            }
        val admitted = PluginMetadataCodecV2.admitManifest(manifest) { moduleId, _ ->
            assertEquals("main", moduleId)
            descriptor
        }

        val primary = admitted.operationSurfaces.single().operations.single { it.id == boundaryId }
        assertInstanceOf(OperationTypeModel.PluginDto::class.java, primary.requestType)
    }

    @Test
    fun `annotated JVM package cannot omit operation identity`() {
        val project = conventionFixture("convention-missing-identity", multiplatform = false, configureIdentity = false)

        val result = runAndFail(project, "packageGlPlugin")

        assertTrue(result.output.contains("ghostlock.pluginId"), result.output)
        assertFalse(Files.exists(project.resolve("build/outputs/glplugin/convention-missing-identity.glplugin.zip")))
    }

    @Test
    fun `JVM convention reuses configuration cache`() {
        val project = conventionFixture("convention-configuration-cache", multiplatform = false)
        runWithConfigurationCache(project, "packageGlPlugin")

        val second = runWithConfigurationCache(project, "packageGlPlugin")

        assertTrue(second.output.contains("Reusing configuration cache"), second.output)
    }

    @Test
    fun `KMP convention packages only the selected production KSP target`() {
        val project = conventionFixture("convention-kmp", multiplatform = true)
        val unrelated = project.resolve(
            "build/generated/ksp/metadata/commonMain/resources/META-INF/ghostlock/operations/stale.json",
        )
        unrelated.parent.createDirectories()
        Files.writeString(unrelated, "{\"stale\":true}")

        val result = run(project, "packageGlPlugin")

        assertEquals(TaskOutcome.SUCCESS, result.task(":kspKotlinJvm")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":mergeGhostLockOperationFragments")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/convention-kmp.glplugin.zip")
        val manifest = ZipFile(archive.toFile()).use { zip ->
            zip.getInputStream(zip.getEntry("manifest.json")).readBytes().decodeToString()
        }
        assertEquals(1, "\"point\":\"ghostlock.operationSurface\"".toRegex().findAll(manifest).count())
    }

    @Test
    fun `Android convention packages only the release KSP variant`() {
        val project = androidConventionFixture("convention-android")
        val unrelated = project.resolve(
            "build/generated/ksp/debug/resources/META-INF/ghostlock/operations/stale.json",
        )
        unrelated.parent.createDirectories()
        Files.writeString(unrelated, "{\"stale\":true}")

        val result = run(project, "packageGlPlugin")

        assertEquals(TaskOutcome.SUCCESS, result.task(":kspReleaseKotlin")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":mergeGhostLockOperationFragments")?.outcome)
        val archive = project.resolve("build/outputs/glplugin/convention-android.glplugin.zip")
        val manifest = ZipFile(archive.toFile()).use { zip ->
            zip.getInputStream(zip.getEntry("manifest.json")).readBytes().decodeToString()
        }
        assertEquals(1, "\"point\":\"ghostlock.operationSurface\"".toRegex().findAll(manifest).count())
    }

    @Test
    fun `invalid operation signatures fail compilation`() {
        val cases = linkedMapOf(
            "non-suspend" to Pair(
                validSurface().replace("suspend fun attack", "fun attack"),
                "must be suspend",
            ),
            "vararg" to Pair(validSurface().replace(
                "suspend fun roundTrip(request: List<Map<String, ULong>>)",
                "suspend fun roundTrip(vararg request: List<Map<String, ULong>>)",
            ), "request must not be vararg"),
            "unsupported-set" to Pair(validSurface().replace(
                "List<Map<String, ULong>>",
                "Set<Map<String, ULong>>",
            ), "Set is not supported"),
            "missing-serializer" to Pair(
                validSurface().replace("@Serializable\ndata class RunRequest", "data class RunRequest"),
                "must have @kotlinx.serialization.Serializable",
            ),
            "default-field" to Pair(
                validSurface().replace("val address: ULong,", "val address: ULong = 0uL,"),
                "must not have a default value",
            ),
            "serial-name" to Pair(
                validSurface()
                    .replace("import kotlinx.serialization.Serializable", "import kotlinx.serialization.Serializable\nimport kotlinx.serialization.SerialName")
                    .replace("val address: ULong,", "@SerialName(\"renamed\") val address: ULong,"),
                "unsupported serialization shape annotation",
            ),
            "custom-serializer" to Pair(
                validSurface()
                    .replace(
                        "import kotlinx.serialization.Serializable",
                        "import kotlinx.serialization.Serializable\nimport kotlinx.serialization.KSerializer",
                    )
                    .replace(
                        "@Serializable\ndata class RunRequest",
                        "@Serializable(with = RunRequestSerializer::class)\ndata class RunRequest",
                    ) + "\nabstract class RunRequestSerializer : KSerializer<RunRequest>\n",
                "custom serializer is not supported",
            ),
            "field-custom-serializer" to Pair(
                validSurface()
                    .replace(
                        "import kotlinx.serialization.Serializable",
                        "import kotlinx.serialization.Serializable\nimport kotlinx.serialization.KSerializer",
                    )
                    .replace(
                        "val metric: Float,",
                        "@Serializable(with = MetricSerializer::class) val metric: Float,",
                    ) + "\nabstract class MetricSerializer : KSerializer<Float>\n",
                "unsupported serialization shape annotation @kotlinx.serialization.Serializable",
            ),
            "contextual-type-use" to Pair(
                validSurface()
                    .replace(
                        "import kotlinx.serialization.Serializable",
                        "import kotlinx.serialization.Serializable\nimport kotlinx.serialization.Contextual",
                    )
                    .replace("val metric: Float,", "val metric: @Contextual Float,"),
                "unsupported serialization shape annotation @kotlinx.serialization.Contextual",
            ),
            "contextual-map-key" to Pair(
                validSurface()
                    .replace(
                        "import kotlinx.serialization.Serializable",
                        "import kotlinx.serialization.Serializable\nimport kotlinx.serialization.Contextual",
                    )
                    .replace(
                        "List<Map<String, ULong>>",
                        "List<Map<@Contextual String, ULong>>",
                    ),
                "unsupported serialization shape annotation @kotlinx.serialization.Contextual",
            ),
            "polymorphic-field" to Pair(
                validSurface()
                    .replace(
                        "import kotlinx.serialization.Serializable",
                        "import kotlinx.serialization.Serializable\nimport kotlinx.serialization.Polymorphic",
                    )
                    .replace("val metric: Float,", "@Polymorphic val metric: Float,"),
                "unsupported serialization shape annotation @kotlinx.serialization.Polymorphic",
            ),
            "file-contextual" to Pair(
                "@file:kotlinx.serialization.UseContextualSerialization(kotlin.Float::class)\n\n" + validSurface(),
                "unsupported serialization file annotation @kotlinx.serialization.UseContextualSerialization",
            ),
            "duplicate-id" to Pair(
                validSurface().replace("@GhostLockOperation(\"round-trip\"", "@GhostLockOperation(\"attack\""),
                "duplicate operation ids",
            ),
            "duplicate-surface" to Pair(
                validSurface() + """

                    @GhostLockOperationSurface("native", "surface.second")
                    interface SecondNativeOperations {
                        @GhostLockOperation("call", "operation.call", [ExecutionDomain.HOST])
                        suspend fun call(request: RunRequest): OperationOutcome<RunResult>
                    }
                """.trimIndent(),
                "duplicate operation surface ids",
            ),
            "numeric-id" to Pair(
                validSurface().replace("@GhostLockOperation(\"attack\"", "@GhostLockOperation(\"1attack\""),
                "operation localId must be a stable code",
            ),
            "colon-id" to Pair(
                validSurface().replace("@GhostLockOperation(\"attack\"", "@GhostLockOperation(\"attack:run\""),
                "operation localId must be a stable code",
            ),
            "slash-key" to Pair(
                validSurface().replace("\"operation.attack\"", "\"operation/attack\""),
                "operation displayNameKey must be a stable code",
            ),
            "overlong-id" to Pair(
                validSurface().replace(
                    "@GhostLockOperation(\"attack\"",
                    "@GhostLockOperation(\"${"A" + "x".repeat(128)}\"",
                ),
                "operation localId must be a stable code",
            ),
        )

        cases.forEach { (name, fixture) ->
            val (source, expected) = fixture
            val result = runAndFail(fixture(name, source), "compileKotlin")
            assertTrue(result.output.contains(expected), "$name: ${result.output}")
        }
    }

    @Test
    fun `recursive dto and dependency dto without exact owner fail compilation`() {
        val recursive = validSurface().replace(
            "val bytes: ByteArray,",
            "val bytes: ByteArray,\n    val child: RunRequest?,",
        )
        assertTrue(
            runAndFail(fixture("recursive", recursive), "compileKotlin").output
                .contains("recursive DTO type graph"),
        )

        val project = dependencyFixture("ambiguous-owner", includeOwner = false)
        val ambiguousResult = runAndFail(project, ":consumer:compileKotlin")
        assertTrue(
            ambiguousResult.output.contains("dependency DTO owner is ambiguous"),
            ambiguousResult.output,
        )
        val configured = dependencyFixture("exact-owner", includeOwner = true)
        assertEquals(TaskOutcome.SUCCESS, run(configured, ":consumer:compileKotlin").task(":consumer:compileKotlin")?.outcome)

        val noPlugin = fixture("serializer-not-generated", validSurface(), serializationPlugin = false)
        val noPluginResult = runAndFail(noPlugin, "compileKotlin")
        assertTrue(noPluginResult.output.contains("serializer"), noPluginResult.output)
    }

    private fun fixture(
        name: String,
        source: String,
        testSource: String? = null,
        serializationPlugin: Boolean = true,
    ): Path {
        val project = temporaryDirectory.resolve(name)
        project.resolve("src/main/kotlin/fixture").createDirectories()
        Files.writeString(project.resolve("settings.gradle.kts"), settings("fixture-$name"))
        Files.writeString(project.resolve("build.gradle.kts"), buildScript(serializationPlugin = serializationPlugin))
        Files.writeString(project.resolve("src/main/kotlin/fixture/Operations.kt"), source)
        if (testSource != null) {
            project.resolve("src/test/kotlin/fixture").createDirectories()
            Files.writeString(project.resolve("src/test/kotlin/fixture/GeneratedDispatcherTest.kt"), testSource)
        }
        return project
    }

    private fun conventionFixture(
        name: String,
        multiplatform: Boolean,
        configureIdentity: Boolean = true,
        source: String = validSurface(),
        manifest: String = operationManifest(),
    ): Path {
        val project = temporaryDirectory.resolve(name)
        val sourceRoot = if (multiplatform) "src/commonMain/kotlin/fixture" else "src/main/kotlin/fixture"
        project.resolve(sourceRoot).createDirectories()
        project.resolve("package").createDirectories()
        val repository = Path.of(requireNotNull(System.getProperty("ghostlock.repository.root")))
        Files.writeString(
            project.resolve("settings.gradle.kts"),
            """
                pluginManagement {
                    includeBuild("${escaped(repository.resolve("build-logic").toString())}")
                    repositories { gradlePluginPortal(); mavenCentral(); google() }
                }
                dependencyResolutionManagement { repositories { mavenCentral(); google() } }
                rootProject.name = "$name"
            """.trimIndent(),
        )
        Files.writeString(
            project.resolve("build.gradle.kts"),
            conventionBuildScript(repository, multiplatform, configureIdentity),
        )
        Files.writeString(project.resolve("$sourceRoot/Operations.kt"), source)
        Files.writeString(project.resolve("package/manifest.json"), manifest)
        return project
    }

    private fun androidConventionFixture(name: String): Path {
        val project = temporaryDirectory.resolve(name)
        project.resolve("src/main/kotlin/fixture").createDirectories()
        project.resolve("package").createDirectories()
        val repository = Path.of(requireNotNull(System.getProperty("ghostlock.repository.root")))
        val processor = escaped(requireNotNull(System.getProperty("ghostlock.operation.processor.jar")))
        val api = escaped(requireNotNull(System.getProperty("ghostlock.plugin.api.jar")))
        val localProperties = repository.resolve("local.properties")
        if (Files.isRegularFile(localProperties)) {
            Files.copy(localProperties, project.resolve("local.properties"))
        }
        val schema = escaped(
            repository.resolve(
                "tools/engineering/openspec/changes/plugin-sdk-v2-exact-design/" +
                    "schemas/plugin-package-v2.schema.json",
            ).toString(),
        )
        Files.writeString(
            project.resolve("settings.gradle.kts"),
            """
                pluginManagement {
                    includeBuild("${escaped(repository.resolve("build-logic").toString())}")
                    repositories { google(); gradlePluginPortal(); mavenCentral() }
                }
                dependencyResolutionManagement { repositories { google(); mavenCentral() } }
                rootProject.name = "$name"
            """.trimIndent(),
        )
        Files.writeString(
            project.resolve("build.gradle.kts"),
            """
                plugins {
                    id("com.android.library") version "9.1.0"
                    id("com.ghostlock.plugin-package")
                }
                android {
                    namespace = "fixture.android"
                    compileSdk {
                        version = release(37) { minorApiLevel = 2 }
                    }
                    defaultConfig { minSdk = 31 }
                }
                dependencies {
                    implementation(files("$api"))
                    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
                    ghostlockOperationProcessor(files("$processor"))
                }
                ghostlockPluginPackage {
                    packageDirectory.set(layout.projectDirectory.dir("package"))
                    schemaFile.set(file("$schema"))
                    operationPluginId.set("dev.fixture")
                    operationModuleId.set("main")
                }
            """.trimIndent(),
        )
        Files.writeString(project.resolve("src/main/kotlin/fixture/Operations.kt"), validSurface())
        Files.writeString(project.resolve("package/manifest.json"), operationManifest())
        return project
    }

    private fun conventionBuildScript(
        repository: Path,
        multiplatform: Boolean,
        configureIdentity: Boolean,
    ): String {
        val processor = escaped(requireNotNull(System.getProperty("ghostlock.operation.processor.jar")))
        val api = escaped(requireNotNull(System.getProperty("ghostlock.plugin.api.jar")))
        val schema = escaped(
            repository.resolve(
                "tools/engineering/openspec/changes/plugin-sdk-v2-exact-design/" +
                    "schemas/plugin-package-v2.schema.json",
            ).toString(),
        )
        val kotlinBlock = if (multiplatform) {
            """
                kotlin {
                    jvm()
                    jvmToolchain(21)
                    sourceSets.commonMain.dependencies {
                        implementation(files("$api"))
                        implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
                    }
                }
            """.trimIndent()
        } else {
            """
                java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
                kotlin { jvmToolchain(21); compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
                dependencies {
                    implementation(files("$api"))
                    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
                }
            """.trimIndent()
        }
        return """
            plugins {
                ${if (multiplatform) "kotlin(\"multiplatform\")" else "kotlin(\"jvm\")"} version "2.4.20"
                kotlin("plugin.serialization") version "2.4.20"
                id("com.ghostlock.plugin-package")
            }
            repositories { mavenCentral(); google() }
            $kotlinBlock
            dependencies { ghostlockOperationProcessor(files("$processor")) }
            ghostlockPluginPackage {
                packageDirectory.set(layout.projectDirectory.dir("package"))
                schemaFile.set(file("$schema"))
                ${if (configureIdentity) "operationPluginId.set(\"dev.fixture\"); operationModuleId.set(\"main\")" else ""}
                ${if (multiplatform) "operationKspTaskName.set(\"kspKotlinJvm\")" else ""}
            }
        """.trimIndent()
    }

    private fun operationManifest(primaryOperationId: String = "attack"): String =
        """
            {"format":{"major":2,"minor":0},"plugin":{"id":"dev.fixture","versionCode":1,"versionName":"Fixture"},"target":{"platform":"DESKTOP_LINUX","architecture":"X86_64"},"hostApi":{"major":2,"minMinor":0},"files":[],"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":[],"extensionPoints":[],"extensions":[{"point":"ghostlock.backend","id":"backend","properties":{"uiFactoryClass":"fixture.BackendUiFactory","operationSurfaceIds":[{"pluginId":"dev.fixture","localId":"native"}],"primaryRunOperation":{"surfaceId":{"pluginId":"dev.fixture","localId":"native"},"operationId":{"localId":"$primaryOperationId"}}}}],"services":[{"interfaceClass":"fixture.NativeOperations","implementationClass":"fixture.NativeService","scope":"RUN_SESSION"}],"stateComponents":[],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()

    private fun dependencyFixture(name: String, includeOwner: Boolean): Path {
        val project = temporaryDirectory.resolve(name)
        project.resolve("dependency/src/main/kotlin/dependency").createDirectories()
        project.resolve("consumer/src/main/kotlin/consumer").createDirectories()
        Files.writeString(
            project.resolve("settings.gradle.kts"),
            settings(name) + "\ninclude(\":dependency\", \"consumer\")\n",
        )
        Files.writeString(
            project.resolve("build.gradle.kts"),
            """
                plugins {
                    kotlin("jvm") version "2.4.20" apply false
                    kotlin("plugin.serialization") version "2.4.20" apply false
                    id("com.google.devtools.ksp") version "2.3.14" apply false
                }
                allprojects { repositories { mavenCentral() } }
            """.trimIndent(),
        )
        Files.writeString(
            project.resolve("dependency/build.gradle.kts"),
            """
                plugins { kotlin("jvm"); kotlin("plugin.serialization") }
                java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
                kotlin { jvmToolchain(21); compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
                dependencies { implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0") }
            """.trimIndent(),
        )
        Files.writeString(
            project.resolve("dependency/src/main/kotlin/dependency/ExternalRequest.kt"),
            """
                package dependency
                import kotlinx.serialization.Serializable
                @Serializable data class ExternalRequest(val value: ULong)
            """.trimIndent(),
        )
        val ownerArg = if (includeOwner) {
            "arg(\"ghostlock.typeOwner.dependency.ExternalRequest\", \"dev.dependency/main\")"
        } else {
            ""
        }
        Files.writeString(
            project.resolve("consumer/build.gradle.kts"),
            buildScript("implementation(project(\":dependency\"))", ownerArg),
        )
        Files.writeString(
            project.resolve("consumer/src/main/kotlin/consumer/Operations.kt"),
            """
                package consumer
                import com.ghostlock.plugin.api.v2.*
                import dependency.ExternalRequest
                @GhostLockOperationSurface("external", "surface.external")
                interface ExternalOperations {
                    @GhostLockOperation("call", "operation.call", [ExecutionDomain.HOST])
                    suspend fun call(request: ExternalRequest): OperationOutcome<ExternalRequest>
                }
            """.trimIndent(),
        )
        return project
    }

    private fun settings(name: String): String =
        """
            pluginManagement { repositories { gradlePluginPortal(); mavenCentral(); google() } }
            dependencyResolutionManagement { repositories { mavenCentral(); google() } }
            rootProject.name = "$name"
        """.trimIndent()

    private fun buildScript(
        extraDependency: String = "",
        extraKspArgument: String = "",
        serializationPlugin: Boolean = true,
    ): String {
        val processor = escaped(requireNotNull(System.getProperty("ghostlock.operation.processor.jar")))
        val api = escaped(requireNotNull(System.getProperty("ghostlock.plugin.api.jar")))
        return """
            plugins {
                kotlin("jvm") version "2.4.20"
                ${if (serializationPlugin) "kotlin(\"plugin.serialization\") version \"2.4.20\"" else ""}
                id("com.google.devtools.ksp") version "2.3.14"
            }
            repositories { mavenCentral(); google() }
            dependencies {
                implementation(files("$api"))
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
                $extraDependency
                ksp(files("$processor"))
                testImplementation("org.junit.jupiter:junit-jupiter:6.0.1")
                testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
                testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.1")
            }
            ksp {
                arg("ghostlock.pluginId", "dev.fixture")
                arg("ghostlock.moduleId", "main")
                $extraKspArgument
            }
            java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
            kotlin { jvmToolchain(21); compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
            tasks.test { useJUnitPlatform() }
        """.trimIndent()
    }

    private fun validSurface(): String =
        """
            package fixture

            import com.ghostlock.plugin.api.v2.*
            import kotlinx.serialization.Serializable

            @Serializable
            data class Profile(val name: String)

            @Serializable
            data class RunRequest(
                val profiles: List<Map<String, ConfigurationRef<Profile>>>,
                val artifacts: List<ArtifactRef>,
                val address: ULong,
                val metric: Float,
                val bytes: ByteArray,
            ) {
                init {
                    if (address == 7uL) error("bad\nrequest\u0001" + "x".repeat(5000))
                }
            }

            @Serializable
            data class RunResult(val address: ULong, val metric: Float)

            @GhostLockOperationSurface("native", "surface.native")
            interface NativeOperations {
                @GhostLockOperation("attack", "operation.attack", [ExecutionDomain.HOST])
                suspend fun attack(request: RunRequest): OperationOutcome<RunResult>

                @GhostLockOperation("round-trip", "operation.round-trip", [ExecutionDomain.HOST, ExecutionDomain.SHIZUKU_SHELL])
                suspend fun roundTrip(request: List<Map<String, ULong>>): OperationOutcome<ByteArray>
            }
        """.trimIndent()

    private fun runtimeTest(): String =
        """
            package fixture

            import com.ghostlock.plugin.api.v2.*
            import java.util.concurrent.atomic.AtomicInteger
            import java.util.concurrent.CancellationException
            import kotlinx.coroutines.suspendCancellableCoroutine
            import kotlinx.coroutines.test.runTest
            import org.junit.jupiter.api.Assertions.*
            import org.junit.jupiter.api.Test

            class GeneratedDispatcherTest {
                private val digest = "11".repeat(32)
                private val record = ConfigurationRef<Profile>(
                    ConfigurationRecordId("profile"),
                    ConfigurationTypeId("dev.fixture", "profile"),
                    digest,
                )
                private val artifact = ArtifactRef("payload", "ko", "22".repeat(32))

                @Test fun generatedRequestEncoderUsesExactDtoAndEnumeratesEveryReferenceOccurrence() {
                    val encoder = NativeOperationsGhostLockOperationRequestEncoder()
                    val typed = RunRequest(
                        profiles = listOf(mapOf("first" to record, "second" to record)),
                        artifacts = listOf(artifact, artifact),
                        address = 9007199254740993uL,
                        metric = 1.5f,
                        bytes = byteArrayOf(1, 2, 3),
                    )
                    val encoded = encoder.encode(ref("attack"), typed)
                    assertEquals(ref("attack"), encoded.operation)
                    assertEquals(request(record, record, artifact, artifact), encoded.value)
                    assertEquals(listOf(record, record), encoded.configurationRefs)
                    assertEquals(listOf(artifact, artifact), encoded.artifactRefs)
                    assertThrows(IllegalArgumentException::class.java) {
                        encoder.encode(ref("attack"), RunResult(1uL, 1.0f))
                    }
                }

                @Test fun exactReferencesAreCheckedOnceAndResultKeepsUnsignedPrecision() = runTest {
                    val resources = Resources()
                    val providers = AtomicInteger()
                    val service = Service(Mode.COMPLETED)
                    val outcome = dispatcher(resources, providers, service).invoke(
                        OperationCall(ref("attack"), request(record, record, artifact, artifact)),
                    )
                    assertTrue(outcome is OperationOutcome.Completed)
                    val result = (outcome as OperationOutcome.Completed).value as OperationValue.ObjectValue
                    assertEquals(
                        "18446744073709551615",
                        (result.value.getValue("address") as OperationValue.UnsignedIntegerValue).canonicalDecimal,
                    )
                    assertEquals(1, resources.configurationChecks)
                    assertEquals(1, resources.artifactChecks)
                    assertEquals(1, providers.get())
                    assertEquals(1, service.calls)
                }

                @Test fun configurationConflictsOutrankMissingWithoutCheckingResources() = runTest {
                    val variants = listOf(
                        record.copy(typeId = ConfigurationTypeId("dev.fixture", "other")) to
                            "resource.configuration.type-mismatch",
                        record.copy(payloadDigest = "33".repeat(32)) to
                            "resource.configuration.digest-mismatch",
                    )
                    variants.forEach { (conflicting, expectedCode) ->
                        val resources = Resources(configurationStatus = FrozenRefStatus.MISSING)
                        val providers = AtomicInteger()
                        val outcome = dispatcher(resources, providers).invoke(
                            OperationCall(ref("attack"), request(record, conflicting, artifact, artifact)),
                        )
                        assertEquals(expectedCode, (outcome as OperationOutcome.Refused).code)
                        assertEquals(0, resources.configurationChecks)
                        assertEquals(0, resources.artifactChecks)
                        assertEquals(0, providers.get())
                    }
                }

                @Test fun artifactConflictsOutrankMissingWithoutCheckingResources() = runTest {
                    val variants = listOf(
                        artifact.copy(kind = "elf") to "resource.artifact.type-mismatch",
                        artifact.copy(digest = "44".repeat(32)) to "resource.artifact.digest-mismatch",
                    )
                    variants.forEach { (conflicting, expectedCode) ->
                        val resources = Resources(artifactStatus = FrozenRefStatus.MISSING)
                        val providers = AtomicInteger()
                        val outcome = dispatcher(resources, providers).invoke(
                            OperationCall(ref("attack"), request(record, record, artifact, conflicting)),
                        )
                        assertEquals(expectedCode, (outcome as OperationOutcome.Refused).code)
                        assertEquals(0, resources.configurationChecks)
                        assertEquals(0, resources.artifactChecks)
                        assertEquals(0, providers.get())
                    }
                }

                @Test fun membershipFailuresRejectBeforeProvider() = runTest {
                    listOf(
                        FrozenRefStatus.MISSING to "resource.configuration.missing",
                        FrozenRefStatus.TYPE_MISMATCH to "resource.configuration.type-mismatch",
                        FrozenRefStatus.DIGEST_MISMATCH to "resource.configuration.digest-mismatch",
                    ).forEach { (status, expectedCode) ->
                        val resources = Resources(configurationStatus = status)
                        val providers = AtomicInteger()
                        val outcome = dispatcher(resources, providers).invoke(
                            OperationCall(ref("attack"), request(record, record, artifact, artifact)),
                        )
                        assertEquals(expectedCode, (outcome as OperationOutcome.Refused).code)
                        assertEquals(1, resources.configurationChecks)
                        assertEquals(1, resources.artifactChecks)
                        assertEquals(0, providers.get())
                    }
                    listOf(
                        FrozenRefStatus.MISSING to "resource.artifact.missing",
                        FrozenRefStatus.TYPE_MISMATCH to "resource.artifact.type-mismatch",
                        FrozenRefStatus.DIGEST_MISMATCH to "resource.artifact.digest-mismatch",
                    ).forEach { (status, expectedCode) ->
                        val resources = Resources(artifactStatus = status)
                        val providers = AtomicInteger()
                        val outcome = dispatcher(resources, providers).invoke(
                            OperationCall(ref("attack"), request(record, record, artifact, artifact)),
                        )
                        assertEquals(expectedCode, (outcome as OperationOutcome.Refused).code)
                        assertEquals(1, resources.configurationChecks)
                        assertEquals(1, resources.artifactChecks)
                        assertEquals(0, providers.get())
                    }
                    val mixed = dispatcher(
                        Resources(
                            configurationStatus = FrozenRefStatus.MISSING,
                            artifactStatus = FrozenRefStatus.TYPE_MISMATCH,
                        ),
                        AtomicInteger(),
                    ).invoke(OperationCall(ref("attack"), request(record, record, artifact, artifact)))
                    assertEquals("resource.artifact.type-mismatch", (mixed as OperationOutcome.Refused).code)
                }

                @Test fun domainAndMalformedRequestsNeverConstructService() = runTest {
                    val domainResources = Resources(executionDomain = ExecutionDomain.SHIZUKU_SHELL)
                    val domainProviders = AtomicInteger()
                    val domain = dispatcher(domainResources, domainProviders).invoke(
                        OperationCall(ref("attack"), request(record, record, artifact, artifact)),
                    )
                    assertEquals("operation.domain.mismatch", (domain as OperationOutcome.Refused).code)
                    assertEquals(0, domainProviders.get())

                    val malformedProviders = AtomicInteger()
                    val malformed = dispatcher(Resources(), malformedProviders).invoke(
                        OperationCall(ref("attack"), OperationValue.ObjectValue(emptyMap())),
                    )
                    assertEquals("operation.request.invalid", (malformed as OperationOutcome.Refused).code)
                    assertEquals("operation request is invalid", malformed.message)
                    assertEquals(0, malformedProviders.get())

                    val hostileProviders = AtomicInteger()
                    val hostile = dispatcher(Resources(), hostileProviders).invoke(
                        OperationCall(ref("attack"), request(record, record, artifact, artifact, address = "7")),
                    )
                    assertEquals("operation request is invalid", (hostile as OperationOutcome.Refused).message)
                    assertEquals(0, hostileProviders.get())
                }

                @Test fun legalTerminalOutcomesPassThroughUnchanged() = runTest {
                    val expected = listOf(
                        Mode.REFUSED to OperationOutcome.Refused("service.refused", "service refused"),
                        Mode.FAILED to OperationOutcome.Failed("service.failed", "service failed", ExternalEffectState.NONE),
                        Mode.CANCELLED to OperationOutcome.Cancelled(ExternalEffectState.HELD),
                        Mode.UNKNOWN to OperationOutcome.Unknown("service.unknown", "service unknown", ExternalEffectState.HELD),
                    )
                    expected.forEach { (mode, terminal) ->
                        val providers = AtomicInteger()
                        val service = Service(mode)
                        val outcome = dispatcher(Resources(), providers, service).invoke(
                            OperationCall(ref("attack"), request(record, record, artifact, artifact)),
                        )
                        assertEquals(terminal, outcome)
                        assertEquals(1, providers.get())
                        assertEquals(1, service.calls)
                    }
                }

                @Test fun hostileProviderAndServiceExceptionsMapToFixedUnknown() = runTest {
                    val messages = listOf("bad\nmessage", "bad\u0001message", "x".repeat(5000))
                    messages.forEach { hostileMessage ->
                        val providerCalls = AtomicInteger()
                        val providerOutcome = NativeOperationsGhostLockOperationDispatcher(Resources()) {
                            providerCalls.incrementAndGet()
                            throw IllegalStateException(hostileMessage)
                        }.invoke(OperationCall(ref("attack"), request(record, record, artifact, artifact)))
                        assertFixedUnknown(providerOutcome)
                        assertEquals(1, providerCalls.get())

                        val service = Service(Mode.THROW, hostileMessage)
                        val serviceOutcome = dispatcher(Resources(), AtomicInteger(), service).invoke(
                            OperationCall(ref("attack"), request(record, record, artifact, artifact)),
                        )
                        assertFixedUnknown(serviceOutcome)
                        assertEquals(1, service.calls)
                    }
                }

                @Test fun suspendedCancellationMapsToCancelledAndInvokesOnce() = runTest {
                    val providers = AtomicInteger()
                    val service = Service(Mode.SUSPEND_CANCEL)
                    val outcome = dispatcher(Resources(), providers, service).invoke(
                        OperationCall(ref("attack"), request(record, record, artifact, artifact)),
                    )
                    assertEquals(OperationOutcome.Cancelled(ExternalEffectState.UNKNOWN), outcome)
                    assertEquals(1, providers.get())
                    assertEquals(1, service.calls)
                }

                @Test fun nonFiniteInputAndResultAreRejectedOrMappedWithoutReentry() = runTest {
                    val inputProviders = AtomicInteger()
                    val nonFiniteInput = dispatcher(Resources(), inputProviders).invoke(
                        OperationCall(
                            ref("attack"),
                            request(record, record, artifact, artifact, metric = "1" + "0".repeat(400)),
                        ),
                    )
                    assertEquals("operation.request.invalid", (nonFiniteInput as OperationOutcome.Refused).code)
                    assertEquals(0, inputProviders.get())

                    val resultProviders = AtomicInteger()
                    val service = Service(Mode.NON_FINITE_RESULT)
                    val nonFiniteResult = dispatcher(Resources(), resultProviders, service).invoke(
                        OperationCall(ref("attack"), request(record, record, artifact, artifact)),
                    )
                    assertFixedUnknown(nonFiniteResult)
                    assertEquals(1, resultProviders.get())
                    assertEquals(1, service.calls)
                }

                private fun ref(id: String) = OperationRef(OperationSurfaceId("dev.fixture", "native"), OperationId(id))

                private fun dispatcher(
                    resources: Resources,
                    providers: AtomicInteger,
                    service: Service = Service(Mode.COMPLETED),
                ) = NativeOperationsGhostLockOperationDispatcher(resources) {
                    providers.incrementAndGet()
                    service
                }

                private fun request(
                    first: ConfigurationRef<Profile>,
                    second: ConfigurationRef<Profile>,
                    firstArtifact: ArtifactRef,
                    secondArtifact: ArtifactRef,
                    address: String = "9007199254740993",
                    metric: String = "1.5",
                ) =
                    OperationValue.ObjectValue(linkedMapOf(
                        "profiles" to OperationValue.ListValue(listOf(
                            OperationValue.ObjectValue(linkedMapOf(
                                "first" to configuration(first),
                                "second" to configuration(second),
                            )),
                        )),
                        "artifacts" to OperationValue.ListValue(listOf(
                            artifactValue(firstArtifact),
                            artifactValue(secondArtifact),
                        )),
                        "address" to OperationValue.UnsignedIntegerValue(address),
                        "metric" to OperationValue.DecimalValue(metric),
                        "bytes" to OperationValue.BytesValue(byteArrayOf(1, 2, 3)),
                    ))

                private fun artifactValue(ref: ArtifactRef) = OperationValue.ObjectValue(linkedMapOf(
                    "id" to OperationValue.StringValue(ref.id),
                    "kind" to OperationValue.StringValue(ref.kind),
                    "digest" to OperationValue.StringValue(ref.digest),
                ))

                private fun configuration(ref: ConfigurationRef<Profile>) = OperationValue.ObjectValue(linkedMapOf(
                    "recordId" to OperationValue.StringValue(ref.recordId.value),
                    "ownerPluginId" to OperationValue.StringValue(ref.typeId.ownerPluginId),
                    "typeLocalId" to OperationValue.StringValue(ref.typeId.localId),
                    "payloadDigest" to OperationValue.StringValue(ref.payloadDigest),
                ))

                private enum class Mode {
                    COMPLETED, REFUSED, FAILED, CANCELLED, UNKNOWN, THROW, SUSPEND_CANCEL, NON_FINITE_RESULT
                }

                private class Service(
                    private val mode: Mode,
                    private val hostileMessage: String = "hostile",
                ) : NativeOperations {
                    var calls = 0
                    override suspend fun attack(request: RunRequest): OperationOutcome<RunResult> {
                        calls++
                        return when (mode) {
                            Mode.COMPLETED -> OperationOutcome.Completed(
                                RunResult(ULong.MAX_VALUE, 1.5f), ExternalEffectState.APPLIED,
                            )
                            Mode.REFUSED -> OperationOutcome.Refused("service.refused", "service refused")
                            Mode.FAILED -> OperationOutcome.Failed(
                                "service.failed", "service failed", ExternalEffectState.NONE,
                            )
                            Mode.CANCELLED -> OperationOutcome.Cancelled(ExternalEffectState.HELD)
                            Mode.UNKNOWN -> OperationOutcome.Unknown(
                                "service.unknown", "service unknown", ExternalEffectState.HELD,
                            )
                            Mode.THROW -> throw IllegalStateException(hostileMessage)
                            Mode.SUSPEND_CANCEL -> suspendCancellableCoroutine { continuation ->
                                continuation.cancel(CancellationException(hostileMessage))
                            }
                            Mode.NON_FINITE_RESULT -> OperationOutcome.Completed(
                                RunResult(ULong.MAX_VALUE, Float.NaN), ExternalEffectState.NONE,
                            )
                        }
                    }
                    override suspend fun roundTrip(request: List<Map<String, ULong>>) =
                        OperationOutcome.Completed(byteArrayOf(1), ExternalEffectState.NONE)
                }

                private class Resources(
                    private val configurationStatus: FrozenRefStatus = FrozenRefStatus.MATCH,
                    private val artifactStatus: FrozenRefStatus = FrozenRefStatus.MATCH,
                    override val executionDomain: ExecutionDomain = ExecutionDomain.HOST,
                ) : RunResources {
                    var configurationChecks = 0
                    var artifactChecks = 0
                    override fun checkConfiguration(ref: ConfigurationRef<*>, expectedValueType: PluginTypeId): FrozenRefStatus {
                        configurationChecks++
                        return configurationStatus
                    }
                    override fun checkArtifact(ref: ArtifactRef): FrozenRefStatus {
                        artifactChecks++
                        return artifactStatus
                    }
                    override fun <T : Any> configuration(ref: ConfigurationRef<T>, type: ConfigurationType<T>): T = error("unused")
                    override fun artifact(ref: ArtifactRef): RunArtifact = error("unused")
                }

                private fun assertFixedUnknown(outcome: OperationCallResult) {
                    assertTrue(outcome is OperationOutcome.Unknown)
                    outcome as OperationOutcome.Unknown
                    assertEquals("operation.failure", outcome.code)
                    assertEquals("operation invocation failed", outcome.message)
                    assertEquals(ExternalEffectState.UNKNOWN, outcome.effect)
                }
            }
        """.trimIndent()

    private fun run(project: Path, task: String) = runner(project, task).build()

    private fun runAndFail(project: Path, task: String) = runner(project, task).buildAndFail()

    private fun runWithConfigurationCache(project: Path, task: String) =
        runner(project, task, configurationCache = true).build()

    private fun runner(
        project: Path,
        task: String,
        configurationCache: Boolean = false,
    ): GradleRunner {
        Files.writeString(
            project.resolve("gradle.properties"),
            "org.gradle.daemon=false\n" +
                "org.gradle.jvmargs=-Xmx1536m -XX:MaxMetaspaceSize=1024m -Dfile.encoding=UTF-8\n" +
                "org.gradle.workers.max=2\n",
        )
        return GradleRunner.create()
            .withProjectDir(project.toFile())
            .withArguments(
                task,
                "--stacktrace",
                if (configurationCache) "--configuration-cache" else "--no-configuration-cache",
            )
    }

    private fun escaped(value: String): String = value.replace("\\", "\\\\")
}
