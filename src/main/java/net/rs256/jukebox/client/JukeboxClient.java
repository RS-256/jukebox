package net.rs256.jukebox.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.rs256.jukebox.command.JukeboxClientCommand;

public class JukeboxClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientConfig.register();
        ExportJob.register();
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> JukeboxClientCommand.register(dispatcher));
    }
}
