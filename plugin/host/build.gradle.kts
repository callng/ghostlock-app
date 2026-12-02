plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
}

evaluationDependsOn(":plugin:host-fixture")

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
        namespace = "com.ghostlock.plugin.host"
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
                api(project(":plugin:core"))
                api(project(":plugin:ui-api"))
                implementation("androidx.compose.runtime:runtime:1.12.1")
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
                implementation(kotlin("reflect"))
            }
        }
        getByName("androidMain").dependsOn(jvmSharedMain)
        getByName("jvmTest") {
            dependencies {
                implementation(project(":plugin:testkit"))
                implementation(project(":plugin:host-fixture"))
                implementation(kotlin("test"))
            }
        }
    }
}

val hostFixtureJar = project(":plugin:host-fixture").tasks.named<Jar>("jar")

tasks.named<Test>("jvmTest") {
    dependsOn(hostFixtureJar)
    systemProperty("ghostlock.host.fixture.jar", hostFixtureJar.get().archiveFile.get().asFile.absolutePath)
}

tasks.named("check") {
    dependsOn(tasks.named("compileAndroidMain"))
}
