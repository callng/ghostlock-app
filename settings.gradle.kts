@file:Suppress("UnstableApiUsage")

pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        /* libsu（KernelSU 的 shell 层）只发在 JitPack。 */
        maven("https://jitpack.io")
    }
}

rootProject.name = "GhostLock"
include(":app")
include(":plugin:api")
include(":plugin:operation-ksp")
include(":plugin:core")
include(":plugin:host")
include(":plugin:host-fixture")
include(":plugin:ui-api")
include(":plugin:testkit")
include(":plugin:packages:diagnose")
