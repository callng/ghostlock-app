package com.ghostlock.buildlogic.pluginpackage

import com.google.devtools.ksp.gradle.KspAATask
import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Delete

abstract class GhostLockPluginPackageExtension {
    abstract val packageDirectory: DirectoryProperty
    abstract val schemaFile: RegularFileProperty
    abstract val archiveFile: RegularFileProperty
    abstract val operationPluginId: Property<String>
    abstract val operationModuleId: Property<String>
    abstract val operationKspTaskName: Property<String>
    abstract val mergedDescriptorFile: RegularFileProperty
}

class GhostLockPluginPackagePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        with(project) {
        val extension = extensions.create(
            "ghostlockPluginPackage",
            GhostLockPluginPackageExtension::class.java,
        )
        extension.schemaFile.convention(
            rootProject.layout.projectDirectory.file(
                "tools/engineering/openspec/changes/plugin-sdk-v2-exact-design/" +
                    "schemas/plugin-package-v2.schema.json",
            ),
        )
        extension.archiveFile.convention(
            layout.buildDirectory.file("outputs/glplugin/${project.name}.glplugin.zip"),
        )
        extension.mergedDescriptorFile.convention(
            layout.buildDirectory.file("generated/ghostlock/manifest.json"),
        )

        val operationProcessor = configurations.create("ghostlockOperationProcessor") {
            isCanBeConsumed = false
            isCanBeResolved = true
            defaultDependencies {
                rootProject.findProject(":plugin:operation-ksp")?.let { processorProject ->
                    add(project.dependencies.project(mapOf("path" to processorProject.path)))
                }
            }
        }
        var kspApplied = false
        fun activateKsp(defaultProductionTask: String?) {
            if (kspApplied) return
            kspApplied = true
            if (defaultProductionTask != null) extension.operationKspTaskName.convention(defaultProductionTask)
            pluginManager.apply("com.google.devtools.ksp")
            extensions.configure(KspExtension::class.java) {
                arg("ghostlock.pluginId", extension.operationPluginId.orElse(""))
                arg("ghostlock.moduleId", extension.operationModuleId.orElse(""))
            }
        }
        mapOf(
            "org.jetbrains.kotlin.jvm" to "kspKotlin",
            "org.jetbrains.kotlin.multiplatform" to null,
            "com.android.application" to "kspReleaseKotlin",
            "com.android.library" to "kspReleaseKotlin",
            "com.android.kotlin.multiplatform.library" to null,
        ).forEach { (kotlinPluginId, defaultTask) ->
            pluginManager.withPlugin(kotlinPluginId) { activateKsp(defaultTask) }
        }

        val mergeTask = tasks.register("mergeGhostLockOperationFragments", MergeOperationFragmentsTask::class.java) {
            group = "build"
            description = "Merge generated operation declarations into the author plugin descriptor."
            authorDescriptorFile.set(extension.packageDirectory.file("manifest.json"))
            operationPluginId.set(extension.operationPluginId)
            operationModuleId.set(extension.operationModuleId)
            mergedDescriptorFile.set(extension.mergedDescriptorFile)
        }
        afterEvaluate {
            val pluginIdConfigured = extension.operationPluginId.isPresent
            val moduleIdConfigured = extension.operationModuleId.isPresent
            require(pluginIdConfigured == moduleIdConfigured) {
                "operationPluginId and operationModuleId must be configured together"
            }
            require(!pluginIdConfigured || kspApplied) {
                "operation identities require a Kotlin/Android package module with KSP"
            }
            if (kspApplied) {
                val producerName = extension.operationKspTaskName.orNull
                    ?: error("operationKspTaskName must select one production KSP compilation")
                val producer = tasks.named(producerName, KspAATask::class.java)
                producer.configure { kspConfig.processorClasspath.from(operationProcessor) }
                val invalidate = tasks.register("invalidateGhostLockOperationPackage", Delete::class.java) {
                    delete(extension.archiveFile, extension.mergedDescriptorFile)
                }
                producer.configure { dependsOn(invalidate) }
                mergeTask.configure {
                    dependsOn(producer)
                    operationFragments.from(producer.map { task ->
                        task.outputs.files.asFileTree.matching {
                            include("**/META-INF/ghostlock/operations/*.json")
                        }
                    })
                    operationDescriptors.from(producer.map { task ->
                        task.outputs.files.asFileTree.matching {
                            include("**/META-INF/ghostlock/operation-descriptors/*.json")
                        }
                    })
                }
            }
        }
        val packageTask = tasks.register("packageGlPlugin", PackageGlPluginV2Task::class.java) {
            group = "build"
            description = "Validate schema, file-table and archive bytes, then assemble one thin .glplugin.zip."
            packageDirectory.set(extension.packageDirectory)
            schemaFile.set(extension.schemaFile)
            manifestFile.set(mergeTask.flatMap(MergeOperationFragmentsTask::mergedDescriptorFile))
            archiveFile.set(extension.archiveFile)
        }
        val elements = configurations.create("glPluginElements") {
            isCanBeConsumed = true
            isCanBeResolved = false
            attributes {
                attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage::class.java, "ghostlock-glplugin"))
                attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category::class.java, Category.DOCUMENTATION))
                attribute(
                    LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE,
                    objects.named(LibraryElements::class.java, "glplugin-zip"),
                )
            }
        }
        artifacts.add(elements.name, packageTask.flatMap(PackageGlPluginV2Task::archiveFile)) {
            builtBy(packageTask)
            type = "glplugin.zip"
        }
        tasks.register("verifyGlPluginPackage") {
            group = "verification"
            description = "Build the plugin archive after schema, file-table and archive-byte validation."
            dependsOn(packageTask)
        }
        }
    }
}
