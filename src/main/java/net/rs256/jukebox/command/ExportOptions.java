package net.rs256.jukebox.command;

import net.rs256.jukebox.client.RenderScheduler;
import org.jspecify.annotations.Nullable;

/**
 * What {@code /cjukebox disc export} was asked for. Options left out keep the defaults of
 * {@link RenderScheduler.Settings#DEFAULT} until there is a config.
 *
 * @param out file name in the exports directory, or null for {@code <disc>_<listener>.wav}
 */
public record ExportOptions(
        String disc,
        @Nullable String out
) {
    public static ExportOptions of(String disc) {
        return new ExportOptions(disc, null);
    }

    public ExportOptions withOut(String out) {
        return new ExportOptions(this.disc, out);
    }

    public RenderScheduler.Settings settings() {
        return RenderScheduler.Settings.DEFAULT;
    }

    /** {@code out} with {@code .wav}, or {@code <disc>_<listener>.wav} with the listener in use */
    public String fileName(String listener) {
        String name;
        if (this.out != null) {
            name = this.out;
        } else {
            name = this.disc + "_" + listener;
        }
        if (name.endsWith(".wav")) {
            return name;
        } else {
            return name + ".wav";
        }
    }
}
