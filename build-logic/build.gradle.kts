plugins {
    `kotlin-dsl`
    `java-gradle-plugin`
}

group = "com.ghostlock.buildlogic"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    implementation("com.google.devtools.ksp:symbol-processing-gradle-plugin:2.3.14")
    implementation("com.networknt:json-schema-validator:3.0.9")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.20.1")

    testImplementation(gradleTestKit())
    testImplementation("org.junit.jupiter:junit-jupiter:6.0.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.1")
}

gradlePlugin {
    plugins {
        register("ghostlockPluginPackage") {
            id = "com.ghostlock.plugin-package"
            implementationClass = "com.ghostlock.buildlogic.pluginpackage.GhostLockPluginPackagePlugin"
            displayName = "GhostLock plugin package convention"
            description = "Validates schema, file-table and archive bytes, then assembles one thin .glplugin.zip."
        }
    }
}

tasks.test {
    useJUnitPlatform()
    systemProperty("ghostlock.repository.root", rootDir.parentFile.absolutePath)
}
