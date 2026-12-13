package net.rs256.jukebox.config;

/** A config change that was refused, with a message for the player. */
public final class ConfigException extends Exception {
    public ConfigException(String message) {
        super(message);
    }
}
