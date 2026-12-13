package net.rs256.jukebox.config;

import java.util.Locale;

/**
 * Where a setting or listener comes from, lowest first: a higher scope wins over a lower one. Free of Minecraft
 * classes, so the listener package can use it.
 */
public enum ConfigScope {
    /** {@code config/jukebox/jukebox.json} */
    GLOBAL,
    /** {@code config/jukebox/world/<level id>.json}, or on the client {@code server/<address>.json} */
    LOCAL,
    /** not written anywhere, used once: dropped when the next recording or export ends */
    FLASH;

    /** the name in commands and messages */
    public String id() {
        return this.name().toLowerCase(Locale.ROOT);
    }
}
