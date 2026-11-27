plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    jvmToolchain(21)
    compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 17
}

dependencies {
    implementation(kotlin("stdlib"))
    compileOnly("com.google.devtools.ksp:symbol-processing-api:2.3.14")

    testImplementation(gradleTestKit())
    testImplementation(project(":plugin:core"))
    testImplementation("org.junit.jupiter:junit-jupiter:6.0.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.12.0")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.1")
}

tasks.test {
    useJUnitPlatform()
    dependsOn(tasks.jar, project(":plugin:api").tasks.named("jar"))
    inputs.files(
        rootProject.fileTree("build-logic") {
            include("build.gradle.kts")
            include("src/main/**")
        },
        rootProject.layout.projectDirectory.file(
            "tools/engineering/openspec/changes/plugin-sdk-v2-exact-design/" +
                "schemas/plugin-package-v2.schema.json",
        ),
    ).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("ghostlock.repository.root", rootDir.absolutePath)
    systemProperty("ghostlock.operation.processor.jar", tasks.jar.get().archiveFile.get().asFile.absolutePath)
    systemProperty(
        "ghostlock.plugin.api.jar",
        project(":plugin:api").tasks.named<Jar>("jar").get().archiveFile.get().asFile.absolutePath,
    )
}
