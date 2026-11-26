package com.ghostlock.buildlogic.pluginpackage

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty

abstract class GhostLockPluginPackageExtension {
    abstract val packageDirectory: DirectoryProperty
    abstract val schemaFile: RegularFileProperty
    abstract val archiveFile: RegularFileProperty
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
        val packageTask = tasks.register("packageGlPlugin", PackageGlPluginV2Task::class.java) {
            group = "build"
            description = "Validate schema, file-table and archive bytes, then assemble one thin .glplugin.zip."
            packageDirectory.set(extension.packageDirectory)
            schemaFile.set(extension.schemaFile)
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
