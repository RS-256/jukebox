package net.rs256.jukebox.listener;

import java.util.UUID;

/** What a listener follows. Kept free of Minecraft classes. */
public sealed interface ListenerDefinition {
    String type();

    /** Follows a player by UUID: eye position and {@code [yaw, pitch]} every tick, across dimensions. */
    record Player(UUID uuid) implements ListenerDefinition {
        public static final String TYPE = "player";

        @Override
        public String type() {
            return TYPE;
        }
    }

    /** fixed point, fixed facing */
    record Position(String dimension, double x, double y, double z, float yaw, float pitch) implements ListenerDefinition {
        public static final String TYPE = "pos";

        @Override
        public String type() {
            return TYPE;
        }
    }
}
