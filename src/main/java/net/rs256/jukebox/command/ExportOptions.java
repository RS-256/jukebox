package net.rs256.jukebox.command;

import net.rs256.jukebox.audio.WavFormat;
import net.rs256.jukebox.client.ClientConfig;
import net.rs256.jukebox.client.RenderScheduler;
import net.rs256.jukebox.config.JukeboxConfig;
import net.minecraft.sounds.SoundSource;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * What {@code /cjukebox disc export} was asked for. Options left out keep the {@code export} defaults of
 * {@link ClientConfig}.
 *
 * @param listener null to let {@link RenderScheduler#defaultListener} pick one
 * @param volumes  category volumes asked for or set in the config; the others come from the sound options
 * @param out      file name in the exports directory, or null for {@code <disc>_<listener>.wav}
 */
public record ExportOptions(
        String disc,
        @Nullable String listener,
        int sampleRate,
        int channels,
        WavFormat format,
        Map<SoundSource, Float> volumes,
        int tailMaxMs,
        boolean applyRangeFilter,
        @Nullable String out
) {
    public static ExportOptions of(String disc) {
        JukeboxConfig.Export export = ClientConfig.current().export();
        Map<SoundSource, Float> volumes;
        if (export.volumes() == null) {
            volumes = Map.of();
        } else {
            volumes = export.volumes();
        }
        return new ExportOptions(disc, null, export.sampleRate(), export.channels(), export.format(), volumes, export.tailMaxMs(), export.applyRangeFilter(), null);
    }

    public ExportOptions withListener(String listener) {
        return new ExportOptions(this.disc, listener, this.sampleRate, this.channels, this.format, this.volumes, this.tailMaxMs, this.applyRangeFilter, this.out);
    }

    public ExportOptions withSampleRate(int sampleRate) {
        return new ExportOptions(this.disc, this.listener, sampleRate, this.channels, this.format, this.volumes, this.tailMaxMs, this.applyRangeFilter, this.out);
    }

    public ExportOptions withChannels(int channels) {
        return new ExportOptions(this.disc, this.listener, this.sampleRate, channels, this.format, this.volumes, this.tailMaxMs, this.applyRangeFilter, this.out);
    }

    public ExportOptions withFormat(WavFormat format) {
        return new ExportOptions(this.disc, this.listener, this.sampleRate, this.channels, format, this.volumes, this.tailMaxMs, this.applyRangeFilter, this.out);
    }

    public ExportOptions withVolume(SoundSource source, float volume) {
        Map<SoundSource, Float> volumes = new EnumMap<>(SoundSource.class);
        volumes.putAll(this.volumes);
        volumes.put(source, volume);
        return new ExportOptions(this.disc, this.listener, this.sampleRate, this.channels, this.format, Collections.unmodifiableMap(volumes), this.tailMaxMs, this.applyRangeFilter, this.out);
    }

    public ExportOptions withTailMaxMs(int tailMaxMs) {
        return new ExportOptions(this.disc, this.listener, this.sampleRate, this.channels, this.format, this.volumes, tailMaxMs, this.applyRangeFilter, this.out);
    }

    public ExportOptions withApplyRangeFilter(boolean applyRangeFilter) {
        return new ExportOptions(this.disc, this.listener, this.sampleRate, this.channels, this.format, this.volumes, this.tailMaxMs, applyRangeFilter, this.out);
    }

    public ExportOptions withOut(String out) {
        return new ExportOptions(this.disc, this.listener, this.sampleRate, this.channels, this.format, this.volumes, this.tailMaxMs, this.applyRangeFilter, out);
    }

    public RenderScheduler.Settings settings() {
        return new RenderScheduler.Settings(this.sampleRate, this.channels, this.format, this.volumes, this.tailMaxMs, this.applyRangeFilter);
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
