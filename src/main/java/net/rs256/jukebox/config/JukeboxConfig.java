package net.rs256.jukebox.config;

import net.minecraft.sounds.SoundSource;
import net.rs256.jukebox.audio.WavFormat;
import net.rs256.jukebox.disc.DiscContainer;
import net.rs256.jukebox.listener.ListenerSampler;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The settings in {@code config/jukebox/jukebox.json}, see {@link ConfigStore}. Only keys that do something are
 * here; the others of SPEC 6 come with their features.
 */
public record JukeboxConfig(Recording recording, Export export, Storage storage) {
    public static final int VERSION = 1;

    public static final int MIN_SAMPLE_RATE = 8000;
    public static final int MAX_SAMPLE_RATE = 192000;
    public static final int MAX_TAIL_MS = 600000;

    /** {@code export.format} and the {@code format} option */
    public static final Map<String, WavFormat> FORMATS;
    /** {@code export.channels} and the {@code channels} option */
    public static final Map<String, Integer> CHANNELS;
    /** {@code storage.codec} */
    public static final Map<String, DiscContainer.Codec> CODECS;

    static {
        Map<String, WavFormat> formats = new LinkedHashMap<>();
        formats.put("f32", WavFormat.PCM_F32);
        formats.put("i32", WavFormat.PCM_I32);
        formats.put("i24", WavFormat.PCM_I24);
        formats.put("i16", WavFormat.PCM_I16);
        formats.put("u8", WavFormat.PCM_U8);
        FORMATS = Collections.unmodifiableMap(formats);
        Map<String, Integer> channels = new LinkedHashMap<>();
        channels.put("mono", 1);
        channels.put("stereo", 2);
        CHANNELS = Collections.unmodifiableMap(channels);
        Map<String, DiscContainer.Codec> codecs = new LinkedHashMap<>();
        codecs.put("deflate", DiscContainer.Codec.DEFLATE);
        codecs.put("raw", DiscContainer.Codec.RAW);
        CODECS = Collections.unmodifiableMap(codecs);
    }

    public static final JukeboxConfig DEFAULT = new JukeboxConfig(
            new Recording(new ListenerSampler.Thresholds(0.01, 0.1f)),
            new Export(48000, WavFormat.PCM_F32, 2, null, true, 10000, "jukebox/exports"),
            new Storage("jukebox/discs", DiscContainer.Codec.DEFLATE)
    );

    public record Recording(ListenerSampler.Thresholds listenerUpdate) {
    }

    /**
     * Defaults of {@code /cjukebox disc export}.
     * @param volumes   null to take every category volume from the sound options when the export starts; otherwise
     *                  the categories listed replace the options and the others are taken from them
     * @param outputDir relative to the game directory, or absolute
     */
    public record Export(
            int sampleRate,
            WavFormat format,
            int channels,
            @Nullable Map<SoundSource, Float> volumes,
            boolean applyRangeFilter,
            int tailMaxMs,
            String outputDir
    ) {
    }

    /**
     * @param discDir relative to the world directory for recording, and also to the game directory for exporting;
     *                or absolute
     * @param codec   of the {@code .disc} files written
     */
    public record Storage(String discDir, DiscContainer.Codec codec) {
    }

    /** The key of {@code value} in {@code choices}, or {@code String.valueOf(value)}. */
    public static <T> String name(Map<String, T> choices, T value) {
        for (Map.Entry<String, T> choice : choices.entrySet()) {
            if (choice.getValue().equals(value)) {
                return choice.getKey();
            }
        }
        return String.valueOf(value);
    }
}
