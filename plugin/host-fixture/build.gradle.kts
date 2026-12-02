plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

kotlin {
    jvmToolchain(21)
    compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":plugin:api"))
    implementation(project(":plugin:ui-api"))
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
    add("ksp", project(":plugin:operation-ksp"))
}

ksp {
    arg("ghostlock.pluginId", "dev.ghostlock.hostfixture")
    arg("ghostlock.moduleId", "main")
}
