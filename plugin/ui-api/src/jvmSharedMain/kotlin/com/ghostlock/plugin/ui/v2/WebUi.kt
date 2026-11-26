package com.ghostlock.plugin.ui.v2

import androidx.compose.runtime.Composable
import com.ghostlock.plugin.api.v2.*

interface CustomRuntimeGateway {
    val channel: CustomChannelRef?

    fun sendBlocking(methodId: String, payload: PluginValue): WebUiResponse
}

fun interface WebUiPlatformHost {
    fun createSession(bundle: VerifiedWebBundleRef, gateway: CustomRuntimeGateway): WebUiSession
}

interface WebUiSession {
    @Composable
    fun Content()

    fun close()
}
