package ru.simplevoiceandchathelper;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;

public final class SimpleVoiceAndChatHelper implements ModInitializer {
    @Override
    public void onInitialize() {
        ServerMessageEvents.CHAT_MESSAGE.register((message, player, params) ->
            ChatBubbles.chat(player, message.getContent().getString()));
        ServerTickEvents.END_SERVER_TICK.register(ChatBubbles::tick);
        ServerLifecycleEvents.SERVER_STARTED.register(VoiceBubbles::start);
        ServerTickEvents.END_SERVER_TICK.register(VoiceBubbles::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            ChatBubbles.clear();
            VoiceBubbles.stop();
        });
    }
}
