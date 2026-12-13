package net.rs256.jukebox.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.rs256.jukebox.config.ConfigLayers;
import net.rs256.jukebox.config.ConfigStore;
import net.rs256.jukebox.config.JukeboxConfig;

import java.nio.file.Path;

/**
 * The config of the client: the global one, the local one of where it is connected over it, and the flash values of
 * {@code /cjukebox config set} over both, which the next export uses up. In singleplayer the local one is
 * {@code world/<level id>.json}, the same file the integrated server reads; on a server it is
 * {@code server/<address>.json} with the address from the server list, read again on joining. Out of a world there
 * is no local one.
 */
public final class ClientConfig {
    private static final ConfigLayers LAYERS = new ConfigLayers(null, null);

    private ClientConfig() {
    }

    public static void register() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, minecraft) -> join(minecraft));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, minecraft) -> LAYERS.setLocal(null, null));
    }

    public static JukeboxConfig current() {
        return LAYERS.effective();
    }

    public static ConfigLayers layers() {
        return LAYERS;
    }

    private static void join(Minecraft minecraft) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server != null) {
            // the integrated server has just read it
            LAYERS.setLocal(ConfigStore.worldFile(ConfigStore.levelId(server)), null);
            return;
        }
        ServerData data = minecraft.getCurrentServer();
        if (data != null) {
            Path file = ConfigStore.serverFile(data.ip);
            LAYERS.setLocal(file, data.ip);
            ConfigStore.reload(file);
        } else {
            LAYERS.setLocal(null, null);
        }
    }
}
