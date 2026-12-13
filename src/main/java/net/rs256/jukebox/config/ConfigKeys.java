package net.rs256.jukebox.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.sounds.SoundSource;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The keys that {@code config set} and friends know. {@code recording.listeners} is not one: the listener commands
 * change it.
 */
public final class ConfigKeys {
    public static final String VOLUMES = "export.volumes";

    /** What a scope holds, in the order of the file. {@link #VOLUMES} is one value, an object or null. */
    public static final List<String> LEAVES = List.of(
            "recording.listenerUpdate.minMove",
            "recording.listenerUpdate.minAngle",
            "export.sampleRate",
            "export.format",
            "export.channels",
            VOLUMES,
            "export.applyRangeFilter",
            "export.tailMaxMs",
            "export.outputDir",
            "storage.discDir",
            "storage.codec"
    );

    /** {@link #LEAVES} and {@code export.volumes.<category>} */
    public static final List<String> COMMAND_KEYS;

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?([eE][+-]?\\d+)?");

    static {
        List<String> keys = new ArrayList<>(LEAVES);
        for (SoundSource source : SoundSource.values()) {
            keys.add(VOLUMES + "." + source.getName());
        }
        COMMAND_KEYS = Collections.unmodifiableList(keys);
    }

    private ConfigKeys() {
    }

    /** The category of {@code export.volumes.<category>}, or null for another key. */
    public static @Nullable SoundSource category(String key) {
        if (!key.startsWith(VOLUMES + ".")) {
            return null;
        }
        String name = key.substring(VOLUMES.length() + 1);
        for (SoundSource source : SoundSource.values()) {
            if (source.getName().equals(name)) {
                return source;
            }
        }
        return null;
    }

    /** Values to suggest for {@code key}. */
    public static List<String> examples(String key) {
        if (category(key) != null) {
            return List.of("0.0", "0.5", "1.0");
        }
        return switch (key) {
            case "recording.listenerUpdate.minMove" -> List.of("0.01");
            case "recording.listenerUpdate.minAngle" -> List.of("0.1");
            case "export.sampleRate" -> List.of("44100", "48000", "96000");
            case "export.format" -> List.copyOf(JukeboxConfig.FORMATS.keySet());
            case "export.channels" -> List.copyOf(JukeboxConfig.CHANNELS.keySet());
            case VOLUMES -> List.of("null");
            case "export.applyRangeFilter" -> List.of("true", "false");
            case "export.tailMaxMs" -> List.of("10000");
            case "export.outputDir" -> List.of(JukeboxConfig.DEFAULT.export().outputDir());
            case "storage.discDir" -> List.of(JukeboxConfig.DEFAULT.storage().discDir());
            case "storage.codec" -> List.copyOf(JukeboxConfig.CODECS.keySet());
            default -> List.of();
        };
    }

    /**
     * A value typed in a command: {@code null}, {@code true}, {@code false}, a number, a JSON string in quotes, or
     * else the text itself as a string.
     */
    public static JsonElement parseValue(String text) {
        String trimmed = text.trim();
        if (trimmed.equals("null")) {
            return JsonNull.INSTANCE;
        }
        if (trimmed.equals("true") || trimmed.equals("false")) {
            return new JsonPrimitive(Boolean.parseBoolean(trimmed));
        }
        if (NUMBER.matcher(trimmed).matches()) {
            return new JsonPrimitive(new BigDecimal(trimmed));
        }
        if (trimmed.startsWith("\"")) {
            try {
                JsonElement element = JsonParser.parseString(trimmed);
                if (element instanceof JsonPrimitive primitive && primitive.isString()) {
                    return primitive;
                }
            } catch (JsonParseException e) {
                // taken as it is below
            }
        }
        return new JsonPrimitive(trimmed);
    }
}
