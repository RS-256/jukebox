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
        int sampleRate,
        @Nullable String out
) {
    public static ExportOptions of(String disc) {
        RenderScheduler.Settings settings = RenderScheduler.Settings.DEFAULT;
        return new ExportOptions(disc, settings.sampleRate(), null);
    }

    public ExportOptions withSampleRate(int sampleRate) {
        return new ExportOptions(this.disc, sampleRate, this.out);
    }

    public ExportOptions withOut(String out) {
        return new ExportOptions(this.disc, this.sampleRate, out);
    }

    public RenderScheduler.Settings settings() {
        RenderScheduler.Settings settings = RenderScheduler.Settings.DEFAULT;
        return new RenderScheduler.Settings(this.sampleRate, settings.channels(), settings.format(), settings.tailMaxMs(), settings.applyRangeFilter());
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
