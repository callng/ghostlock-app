package com.ghostlock.plugin.ui.v2

import androidx.compose.runtime.Composable
import com.ghostlock.plugin.api.v2.ConfigurationSourceFactory
import com.ghostlock.plugin.api.v2.ConsumerOptions
import com.ghostlock.plugin.api.v2.ExactExtensionRef
import com.ghostlock.plugin.api.v2.PluginContext
import com.ghostlock.plugin.api.v2.SourceContext
import com.ghostlock.plugin.api.v2.SourceOpenInput

interface PluginNavigation {
    fun open(route: String)

    fun back(): Boolean
}

interface PluginUiContext {
    val plugin: PluginContext
    val extension: ExactExtensionRef
    val navigation: PluginNavigation
}

interface ConsumerUiContext : PluginUiContext

fun interface ConsumerUiFactory {
    fun create(context: ConsumerUiContext): ConsumerOptionsSession
}

interface ConsumerOptionsSession : AutoCloseable {
    @Composable
    fun Content()

    fun options(): ConsumerOptions

    override fun close()
}

fun interface ConsumerModalContentFactory {
    fun create(context: ConsumerUiContext): ConsumerModalContentSession
}

interface ConsumerModalContentSession : AutoCloseable {
    @Composable
    fun Content()

    override fun close()
}

interface InteractiveConfigurationSource<T : Any> : com.ghostlock.plugin.api.v2.ConfigurationSource<T> {
    @Composable
    fun Content()
}

interface InteractiveConfigurationSourceFactory<T : Any> : ConfigurationSourceFactory<T> {
    override fun open(input: SourceOpenInput, context: SourceContext): InteractiveConfigurationSource<T>
}
