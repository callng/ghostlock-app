plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.compose")
}

val pluginV2SchemaSource = rootProject.file(
    "tools/engineering/openspec/changes/plugin-sdk-v2-exact-design/schemas/plugin-package-v2.schema.json",
)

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
        namespace = "com.ghostlock.plugin.testkit"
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
                api(project(":plugin:ui-api"))
                api("androidx.compose.runtime:runtime:1.12.1")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
            }
        }
        getByName("androidMain").dependsOn(jvmSharedMain)
        getByName("jvmTest") {
            dependencies {
                implementation(project(":plugin:core"))
                implementation(kotlin("test"))
                implementation("com.networknt:json-schema-validator:3.0.9")
            }
        }
    }
}

tasks.named<Test>("jvmTest") {
    systemProperty("ghostlock.plugin.v2.schema.source", pluginV2SchemaSource.absolutePath)
}

tasks.named("check") {
    dependsOn(tasks.named("compileAndroidMain"))
}
