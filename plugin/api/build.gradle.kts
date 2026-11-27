import org.gradle.api.DefaultTask
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.TaskAction

plugins {
    `java-library`
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

abstract class VerifyApiDumpTask : DefaultTask() {
    @get:InputFile
    abstract val expected: RegularFileProperty

    @get:InputFile
    abstract val actual: RegularFileProperty

    @TaskAction
    fun verify() {
        val expectedBytes = expected.get().asFile.readBytes()
        val actualBytes = actual.get().asFile.readBytes()
        check(expectedBytes.contentEquals(actualBytes)) {
            "plugin API v2 ABI dump changed; inspect the public surface and run updatePluginApiV2Dump only for an approved ABI change"
        }
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
        javaParameters = true
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 17
}

dependencies {
    api(kotlin("stdlib"))
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-serialization-core:1.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation(kotlin("reflect"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
}

val generatedV2ApiDump = layout.buildDirectory.file("reports/api/plugin-api-v2.txt")
val committedV2ApiDump = layout.projectDirectory.file("api/plugin-api-v2.txt")

val generatePluginApiV2Dump = tasks.register<JavaExec>("generatePluginApiV2Dump") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.ghostlock.plugin.api.v2.ApiDumpGenerator"
    args(
        sourceSets.main.get().output.classesDirs.files.joinToString(File.pathSeparator) { it.absolutePath },
        generatedV2ApiDump.get().asFile.absolutePath,
    )
    inputs.files(sourceSets.main.get().output.classesDirs)
    outputs.file(generatedV2ApiDump)
}

val updatePluginApiV2Dump = tasks.register<JavaExec>("updatePluginApiV2Dump") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.ghostlock.plugin.api.v2.ApiDumpGenerator"
    args(
        sourceSets.main.get().output.classesDirs.files.joinToString(File.pathSeparator) { it.absolutePath },
        committedV2ApiDump.asFile.absolutePath,
    )
    inputs.files(sourceSets.main.get().output.classesDirs)
    outputs.upToDateWhen { false }
}

val checkPluginApiV2Dump = tasks.register<VerifyApiDumpTask>("checkPluginApiV2Dump") {
    dependsOn(generatePluginApiV2Dump)
    expected.set(committedV2ApiDump)
    actual.set(generatedV2ApiDump)
}

tasks.check {
    dependsOn(checkPluginApiV2Dump)
}
