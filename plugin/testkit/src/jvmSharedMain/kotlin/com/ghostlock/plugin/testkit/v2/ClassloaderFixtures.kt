package com.ghostlock.plugin.testkit.v2

import java.util.Collections

object ProtectedNamespaceFixtures {
    private val prefixes = listOf(
        "java.",
        "javax.",
        "kotlin.",
        "kotlinx.coroutines.",
        "androidx.compose.",
        "com.ghostlock.plugin.api.",
        "com.ghostlock.plugin.ui.",
    )

    fun protectedPrefixes(): List<String> = Collections.unmodifiableList(ArrayList(prefixes))

    fun isProtected(className: String): Boolean {
        require(className.isNotBlank()) { "className must not be blank" }
        return prefixes.any(className::startsWith)
    }

    fun violations(definedClassNames: Iterable<String>): List<String> {
        val snapshot = definedClassNames.toList()
        require(snapshot.none(String::isBlank)) { "definedClassNames contains a blank name" }
        return Collections.unmodifiableList(snapshot.filter(::isProtected))
    }

    fun requirePluginPrivate(definedClassNames: Iterable<String>) {
        val violations = violations(definedClassNames)
        check(violations.isEmpty()) { "plugin defines protected classes: $violations" }
    }
}

enum class FixturePayloadSide {
    UI,
    RUNTIME,
}

enum class FixtureNativeOwner {
    PLUGIN_RUNTIME_CHILD,
    HOST,
}

class PayloadDefinitionFixture(
    val side: FixturePayloadSide,
    definedClasses: List<String>,
    nativeLibraries: List<String>,
) {
    val definedClasses: List<String> = Collections.unmodifiableList(ArrayList(definedClasses))
    val nativeLibraries: List<String> = Collections.unmodifiableList(ArrayList(nativeLibraries))

    init {
        require(this.definedClasses.none(String::isBlank)) { "definedClasses contains a blank name" }
        require(this.nativeLibraries.none(String::isBlank)) { "nativeLibraries contains a blank path" }
    }
}

data class RuntimeNativeOwnershipFixture(
    val jnaOwner: FixtureNativeOwner,
    val dsoOwner: FixtureNativeOwner,
)

object ClassloaderBoundaryFixtures {
    fun requireValid(
        ui: PayloadDefinitionFixture,
        runtime: PayloadDefinitionFixture,
        nativeOwnership: RuntimeNativeOwnershipFixture,
    ) {
        require(ui.side == FixturePayloadSide.UI) { "ui fixture must use UI side" }
        require(runtime.side == FixturePayloadSide.RUNTIME) { "runtime fixture must use RUNTIME side" }
        require(ui.definedClasses.size == ui.definedClasses.toSet().size) {
            "UI payload defines a class more than once"
        }
        require(runtime.definedClasses.size == runtime.definedClasses.toSet().size) {
            "runtime payload defines a class more than once"
        }
        ProtectedNamespaceFixtures.requirePluginPrivate(ui.definedClasses)
        ProtectedNamespaceFixtures.requirePluginPrivate(runtime.definedClasses)
        require(ui.nativeLibraries.isEmpty()) { "UI payload cannot have a native search path" }
        require(nativeOwnership.jnaOwner == FixtureNativeOwner.PLUGIN_RUNTIME_CHILD) {
            "JNA must be owned by the plugin runtime child"
        }
        require(nativeOwnership.dsoOwner == FixtureNativeOwner.PLUGIN_RUNTIME_CHILD) {
            "DSO mappings must be owned by the plugin runtime child"
        }
    }
}
