import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.TaskAction

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

abstract class VerifyUiApiDumpTask : DefaultTask() {
    @get:InputFile
    abstract val expected: RegularFileProperty

    @get:InputFile
    abstract val actual: RegularFileProperty

    @TaskAction
    fun verify() {
        check(expected.get().asFile.readBytes().contentEquals(actual.get().asFile.readBytes())) {
            "plugin UI API v2 ABI dump changed; inspect the public surface and run updatePluginUiApiV2Dump only for an approved ABI change"
        }
    }
}

kotlin {
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmShared") {
                withJvm()
                withAndroidTarget()
            }
        }
    }

    android {
        namespace = "com.ghostlock.plugin.ui"
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 31
    }
    jvm()
    jvmToolchain(21)

    sourceSets {
        val jvmSharedMain = getByName("jvmSharedMain") {
            dependencies {
                api(project(":plugin:api"))
                api("androidx.compose.runtime:runtime:1.12.1")
            }
        }
        getByName("androidMain").dependsOn(jvmSharedMain)
        getByName("jvmTest") {
            dependencies {
                implementation(kotlin("test"))
                implementation(kotlin("reflect"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            }
        }
    }
}

val jvmMain = kotlin.targets.getByName("jvm").compilations.getByName("main")
val jvmTest = kotlin.targets.getByName("jvm").compilations.getByName("test")
val jvmMainClasses = layout.buildDirectory.dir("classes/kotlin/jvm/main")
val generatedV2ApiDump = layout.buildDirectory.file("reports/api/plugin-ui-api-v2.txt")
val committedV2ApiDump = layout.projectDirectory.file("api/plugin-ui-api-v2.txt")

val generatePluginUiApiV2Dump = tasks.register<JavaExec>("generatePluginUiApiV2Dump") {
    dependsOn(tasks.named("jvmTestClasses"))
    classpath = files(jvmTest.output.allOutputs, jvmTest.runtimeDependencyFiles)
    mainClass = "com.ghostlock.plugin.ui.v2.UiApiDumpGeneratorKt"
    args(
        jvmMainClasses.get().asFile.absolutePath,
        generatedV2ApiDump.get().asFile.absolutePath,
    )
    inputs.files(jvmMain.output.classesDirs)
    outputs.file(generatedV2ApiDump)
}

tasks.register<JavaExec>("updatePluginUiApiV2Dump") {
    dependsOn(tasks.named("jvmTestClasses"))
    classpath = files(jvmTest.output.allOutputs, jvmTest.runtimeDependencyFiles)
    mainClass = "com.ghostlock.plugin.ui.v2.UiApiDumpGeneratorKt"
    args(
        jvmMainClasses.get().asFile.absolutePath,
        committedV2ApiDump.asFile.absolutePath,
    )
    inputs.files(jvmMain.output.classesDirs)
    outputs.upToDateWhen { false }
}

val checkPluginUiApiV2Dump = tasks.register<VerifyUiApiDumpTask>("checkPluginUiApiV2Dump") {
    dependsOn(generatePluginUiApiV2Dump)
    expected.set(committedV2ApiDump)
    actual.set(generatedV2ApiDump)
}

tasks.named<Test>("jvmTest") {
    dependsOn(tasks.named("bundleAndroidMainAar"))
    systemProperty("ghostlock.plugin.ui.api.dump", committedV2ApiDump.asFile.absolutePath)
    systemProperty(
        "ghostlock.plugin.ui.android.aar",
        layout.buildDirectory.file("outputs/aar/ui-api.aar").get().asFile.absolutePath,
    )
}

tasks.named("check") {
    dependsOn(checkPluginUiApiV2Dump, tasks.named("compileAndroidMain"))
}
