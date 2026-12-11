package net.rs256.jukebox.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.storage.LevelResource;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.listener.ListenerSampler;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The config files in {@code config/jukebox/}: the global {@code jukebox.json}, read once when the game starts, and
 * the local {@code world/<level id>.json} and {@code server/<address>.json}, read over the global one.
 * <p>
 * A missing global file is written with the defaults; a missing local file changes nothing and is not written.
 * A key that is missing keeps the value under it (the default for the global file, the global value for a local
 * one); one that is invalid keeps it too, with a warning in the log, and so does an unknown key. A file that cannot
 * be read at all changes nothing and is left as it is. The JSON is read leniently, so comments are allowed.
 */
public final class ConfigStore {
    public static final String GLOBAL_FILE = "jukebox.json";
    public static final String WORLD_DIR = "world";
    public static final String SERVER_DIR = "server";
    /** Kept in a local file to tell what it is for when its name had to be changed; not read. */
    public static final String IDENTITY_KEY = "identity";

    static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().serializeNulls().create();

    private static volatile JukeboxConfig global = JukeboxConfig.DEFAULT;

    private ConfigStore() {
    }

    public static JukeboxConfig global() {
        return global;
    }

    public static Path globalFile() {
        return directory().resolve(GLOBAL_FILE);
    }

    /** {@code world/<levelId>.json}; a level id is a directory name already, so it is used as it is. */
    public static Path worldFile(String levelId) {
        return directory().resolve(WORLD_DIR).resolve(levelId + ".json");
    }

    /** {@code server/<address>.json}, see {@link #serverFileName} */
    public static Path serverFile(String address) {
        return directory().resolve(SERVER_DIR).resolve(serverFileName(address) + ".json");
    }

    /**
     * The save directory name of the world of {@code server}, which is {@code level-name} on a dedicated server.
     */
    public static String levelId(MinecraftServer server) {
        Path name = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
        return String.valueOf(name);
    }

    /**
     * {@code address} in lower case. When it has characters other than {@code a-z 0-9 . _ -}, or starts with a dot,
     * those become {@code _} and the first 8 hex digits of the SHA-1 of the lower case address are added after a
     * {@code -}, so {@code play.example.com:25565} is {@code play.example.com_25565-<sha1>}.
     */
    public static String serverFileName(String address) {
        String lower = address.toLowerCase(Locale.ROOT);
        StringBuilder name = new StringBuilder(lower.length());
        boolean changed = false;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            boolean allowed = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || (c == '.' && i > 0);
            if (allowed) {
                name.append(c);
            } else {
                name.append('_');
                changed = true;
            }
        }
        if (!changed && !lower.isEmpty()) {
            return lower;
        }
        try {
            byte[] sha1 = MessageDigest.getInstance("SHA-1").digest(lower.getBytes(StandardCharsets.UTF_8));
            return name + "-" + HexFormat.of().formatHex(sha1, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path directory() {
        return FabricLoader.getInstance().getConfigDir().resolve(JukeboxMod.MOD_ID);
    }

    /** {@code base} with {@code file} read over it; {@code base} when the file is missing or cannot be read. */
    public static JukeboxConfig loadLocal(JukeboxConfig base, Path file) {
        if (!Files.exists(file)) {
            return base;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement root = JsonParser.parseReader(reader);
            JukeboxConfig config = fromJson(base, root, true, warning -> JukeboxMod.LOGGER.warn("{}: {}", file, warning));
            JukeboxMod.LOGGER.info("Read the config {}", file);
            return config;
        } catch (IOException | JsonParseException e) {
            JukeboxMod.LOGGER.error("Could not read {}, ignoring it", file, e);
            return base;
        }
    }

    public static void load() {
        Path file = globalFile();
        if (!Files.exists(file)) {
            global = JukeboxConfig.DEFAULT;
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, GSON.toJson(toJson(JukeboxConfig.DEFAULT)) + "\n", StandardCharsets.UTF_8);
                JukeboxMod.LOGGER.info("Wrote the default config to {}", file);
            } catch (IOException e) {
                JukeboxMod.LOGGER.error("Could not write the default config to {}", file, e);
            }
            return;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement root = JsonParser.parseReader(reader);
            global = fromJson(JukeboxConfig.DEFAULT, root, false, warning -> JukeboxMod.LOGGER.warn("{}: {}", file, warning));
        } catch (IOException | JsonParseException e) {
            JukeboxMod.LOGGER.error("Could not read {}, using the defaults", file, e);
            global = JukeboxConfig.DEFAULT;
        }
    }

    public static JsonObject toJson(JukeboxConfig config) {
        JsonObject root = new JsonObject();
        root.addProperty("version", JukeboxConfig.VERSION);

        JsonObject recording = new JsonObject();
        JsonObject listenerUpdate = new JsonObject();
        listenerUpdate.addProperty("minMove", config.recording().listenerUpdate().minMove());
        listenerUpdate.addProperty("minAngle", config.recording().listenerUpdate().minAngle());
        recording.add("listenerUpdate", listenerUpdate);
        root.add("recording", recording);

        JukeboxConfig.Export export = config.export();
        JsonObject exportJson = new JsonObject();
        exportJson.addProperty("sampleRate", export.sampleRate());
        exportJson.addProperty("format", JukeboxConfig.name(JukeboxConfig.FORMATS, export.format()));
        exportJson.addProperty("channels", JukeboxConfig.name(JukeboxConfig.CHANNELS, export.channels()));
        if (export.volumes() == null) {
            exportJson.add("volumes", JsonNull.INSTANCE);
        } else {
            JsonObject volumes = new JsonObject();
            for (Map.Entry<SoundSource, Float> volume : export.volumes().entrySet()) {
                volumes.addProperty(volume.getKey().getName(), volume.getValue());
            }
            exportJson.add("volumes", volumes);
        }
        exportJson.addProperty("applyRangeFilter", export.applyRangeFilter());
        exportJson.addProperty("tailMaxMs", export.tailMaxMs());
        exportJson.addProperty("outputDir", export.outputDir());
        root.add("export", exportJson);

        JsonObject storage = new JsonObject();
        storage.addProperty("discDir", config.storage().discDir());
        storage.addProperty("codec", JukeboxConfig.name(JukeboxConfig.CODECS, config.storage().codec()));
        root.add("storage", storage);
        return root;
    }

    /**
     * @param base     the values of the keys that are missing or wrong
     * @param local    whether {@link #IDENTITY_KEY} is allowed
     * @param warnings gets {@code <key>: <problem>} for every key that keeps the value of {@code base} for being wrong
     */
    public static JukeboxConfig fromJson(JukeboxConfig base, JsonElement root, boolean local, Consumer<String> warnings) {
        Section section = new Section(warnings, "", root);
        JsonElement version = section.get("version");
        if (version != null && !(version instanceof JsonPrimitive primitive && primitive.isNumber() && primitive.getAsDouble() == JukeboxConfig.VERSION)) {
            warnings.accept("version: " + version + " is not supported, ignoring the file");
            return base;
        }
        if (local) {
            section.get(IDENTITY_KEY);
        }

        Section recording = section.section("recording");
        // read by ListenerConfig, which keeps the scopes apart
        recording.get("listeners");
        Section listenerUpdate = recording.section("listenerUpdate");
        ListenerSampler.Thresholds thresholds = new ListenerSampler.Thresholds(
                listenerUpdate.number("minMove", base.recording().listenerUpdate().minMove(), 0.0, Double.MAX_VALUE),
                (float) listenerUpdate.number("minAngle", base.recording().listenerUpdate().minAngle(), 0.0, 360.0)
        );
        listenerUpdate.finish();
        recording.finish();

        JukeboxConfig.Export baseExport = base.export();
        Section export = section.section("export");
        JukeboxConfig.Export exportConfig = new JukeboxConfig.Export(
                export.integer("sampleRate", baseExport.sampleRate(), JukeboxConfig.MIN_SAMPLE_RATE, JukeboxConfig.MAX_SAMPLE_RATE),
                export.choice("format", JukeboxConfig.FORMATS, baseExport.format()),
                export.choice("channels", JukeboxConfig.CHANNELS, baseExport.channels()),
                export.volumes("volumes", baseExport.volumes()),
                export.bool("applyRangeFilter", baseExport.applyRangeFilter()),
                export.integer("tailMaxMs", baseExport.tailMaxMs(), 0, JukeboxConfig.MAX_TAIL_MS),
                export.path("outputDir", baseExport.outputDir())
        );
        export.finish();

        Section storage = section.section("storage");
        JukeboxConfig.Storage storageConfig = new JukeboxConfig.Storage(
                storage.path("discDir", base.storage().discDir()),
                storage.choice("codec", JukeboxConfig.CODECS, base.storage().codec())
        );
        storage.finish();

        section.finish();
        return new JukeboxConfig(new JukeboxConfig.Recording(thresholds), exportConfig, storageConfig);
    }

    /** One JSON object of the config, remembering which keys were read so the rest can be reported. */
    private static final class Section {
        private final Consumer<String> warnings;
        private final String path;
        private final JsonObject object;
        private final Set<String> read = new HashSet<>();

        /** {@code element} that is missing, null or not an object reads as an empty one, which changes nothing */
        private Section(Consumer<String> warnings, String path, @Nullable JsonElement element) {
            this.warnings = warnings;
            this.path = path;
            if (element == null || element.isJsonNull()) {
                this.object = new JsonObject();
            } else if (element.isJsonObject()) {
                this.object = element.getAsJsonObject();
            } else {
                this.object = new JsonObject();
                if (path.isEmpty()) {
                    warnings.accept("expected an object, ignored");
                } else {
                    warnings.accept(path + ": expected an object, ignored");
                }
            }
        }

        private String key(String key) {
            if (this.path.isEmpty()) {
                return key;
            } else {
                return this.path + "." + key;
            }
        }

        /** null when missing or JSON null */
        private @Nullable JsonElement get(String key) {
            this.read.add(key);
            JsonElement element = this.object.get(key);
            if (element == null || element.isJsonNull()) {
                return null;
            }
            return element;
        }

        private void invalid(String key, String expected, JsonElement found) {
            this.warnings.accept(this.key(key) + ": expected " + expected + ", found " + found + ", ignored");
        }

        private Section section(String key) {
            return new Section(this.warnings, this.key(key), this.get(key));
        }

        private int integer(String key, int fallback, int min, int max) {
            JsonElement element = this.get(key);
            if (element == null) {
                return fallback;
            }
            if (element instanceof JsonPrimitive primitive && primitive.isNumber()) {
                double value = primitive.getAsDouble();
                if (value == Math.rint(value) && value >= min && value <= max) {
                    return (int) value;
                }
            }
            this.invalid(key, "an integer from " + min + " to " + max, element);
            return fallback;
        }

        private double number(String key, double fallback, double min, double max) {
            JsonElement element = this.get(key);
            if (element == null) {
                return fallback;
            }
            if (element instanceof JsonPrimitive primitive && primitive.isNumber()) {
                double value = primitive.getAsDouble();
                if (value >= min && value <= max) {
                    return value;
                }
            }
            if (max == Double.MAX_VALUE) {
                this.invalid(key, "a number of at least " + min, element);
            } else {
                this.invalid(key, "a number from " + min + " to " + max, element);
            }
            return fallback;
        }

        private boolean bool(String key, boolean fallback) {
            JsonElement element = this.get(key);
            if (element == null) {
                return fallback;
            }
            if (element instanceof JsonPrimitive primitive && primitive.isBoolean()) {
                return primitive.getAsBoolean();
            }
            this.invalid(key, "true or false", element);
            return fallback;
        }

        private <T> T choice(String key, Map<String, T> choices, T fallback) {
            JsonElement element = this.get(key);
            if (element == null) {
                return fallback;
            }
            if (element instanceof JsonPrimitive primitive && primitive.isString()) {
                T value = choices.get(primitive.getAsString());
                if (value != null) {
                    return value;
                }
            }
            this.invalid(key, "one of " + String.join(", ", choices.keySet()), element);
            return fallback;
        }

        private String path(String key, String fallback) {
            JsonElement element = this.get(key);
            if (element == null) {
                return fallback;
            }
            if (element instanceof JsonPrimitive primitive && primitive.isString() && !primitive.getAsString().isEmpty()) {
                try {
                    Path.of(primitive.getAsString());
                    return primitive.getAsString();
                } catch (InvalidPathException e) {
                    // reported below
                }
            }
            this.invalid(key, "a directory path", element);
            return fallback;
        }

        /** null stays null; in an object, a category that is unknown or out of range is left out */
        private @Nullable Map<SoundSource, Float> volumes(String key, @Nullable Map<SoundSource, Float> fallback) {
            this.read.add(key);
            JsonElement element = this.object.get(key);
            if (element == null) {
                return fallback;
            }
            if (element.isJsonNull()) {
                return null;
            }
            if (!element.isJsonObject()) {
                this.invalid(key, "null or an object of category volumes", element);
                return fallback;
            }
            Map<SoundSource, Float> volumes = new EnumMap<>(SoundSource.class);
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                SoundSource category = null;
                for (SoundSource source : SoundSource.values()) {
                    if (source.getName().equals(entry.getKey())) {
                        category = source;
                    }
                }
                String volumeKey = key + "." + entry.getKey();
                if (category == null) {
                    this.warnings.accept(this.key(volumeKey) + ": unknown category, ignored");
                    continue;
                }
                if (entry.getValue() instanceof JsonPrimitive primitive && primitive.isNumber()
                        && primitive.getAsDouble() >= 0.0 && primitive.getAsDouble() <= 1.0) {
                    volumes.put(category, primitive.getAsFloat());
                } else {
                    this.warnings.accept(this.key(volumeKey) + ": expected a number from 0.0 to 1.0, found " + entry.getValue() + ", ignored");
                }
            }
            return Collections.unmodifiableMap(volumes);
        }

        private void finish() {
            for (String key : this.object.keySet()) {
                if (!this.read.contains(key)) {
                    this.warnings.accept(this.key(key) + ": unknown key, ignored");
                }
            }
        }
    }
}
