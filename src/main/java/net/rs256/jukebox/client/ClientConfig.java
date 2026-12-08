package net.rs256.jukebox.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.server.IntegratedServer;
import net.rs256.jukebox.config.ConfigStore;
import net.rs256.jukebox.config.JukeboxConfig;
import org.jspecify.annotations.Nullable;

/**
 * The config of the client: the global one with the local one of where it is connected over it, read on joining.
 * In singleplayer that is {@code world/<level id>.json}, the same file the integrated server reads; on a server it is
 * {@code server/<address>.json} with the address from the server list. Out of a world it is the global one.
 */
public final class ClientConfig {
    private static volatile @Nullable JukeboxConfig current;

    private ClientConfig() {
    }

    public static void register() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, minecraft) -> current = load(minecraft));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, minecraft) -> current = null);
    }

    public static JukeboxConfig current() {
        JukeboxConfig config = current;
        if (config == null) {
            return ConfigStore.global();
        }
        return config;
    }

    private static JukeboxConfig load(Minecraft minecraft) {
        JukeboxConfig global = ConfigStore.global();
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server != null) {
            return ConfigStore.loadLocal(global, ConfigStore.worldFile(ConfigStore.levelId(server)));
        }
        ServerData data = minecraft.getCurrentServer();
        if (data != null) {
            return ConfigStore.loadLocal(global, ConfigStore.serverFile(data.ip));
        }
        return global;
    }
}
