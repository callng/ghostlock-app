package com.ghostlock.plugin.api.v2;

public interface CustomRuntimeInbox {
    CustomChannelRef channel();
    CustomRuntimeMessage receive() throws PluginException;
    void respond(CustomRuntimeResponse response) throws PluginException;
}
