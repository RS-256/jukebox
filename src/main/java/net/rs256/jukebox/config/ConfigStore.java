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
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The config files in {@code config/jukebox/}: the global {@code jukebox.json} and the local
 * {@code world/<level id>.json} and {@code server/<address>.json}, which go over it (see {@link ConfigLayers}).
 * <p>
 * Every file is read once into a cache that the server and the client share, and read again by {@link #reload} or
 * when it is changed through {@link #edit}. A missing global file is written with the defaults when the game starts;
 * a missing local file is an empty one and is made only by {@link #edit}.
 * A key that is missing keeps the value under it (the default for the global file, the global value for a local
 * one); one that is invalid keeps it too, with a warning in the log when the file is read, and so does an unknown
 * key. A file that cannot be read at all is an empty one and is left as it is. The JSON is read leniently, so
 * comments are allowed, but {@link #edit} does not keep them.
 */
public final class ConfigStore {
    public static final String GLOBAL_FILE = "jukebox.json";
    public static final String WORLD_DIR = "world";
    public static final String SERVER_DIR = "server";
    /** Kept in a local file to tell what it is for when its name had to be changed; not read. */
    public static final String IDENTITY_KEY = "identity";

    static final Gson GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().serializeNulls().create();

    /** Never changed once put: an edit puts a new object. */
    private static final Map<Path, JsonObject> FILES = new ConcurrentHashMap<>();
    private static final Object EDIT_LOCK = new Object();

    @FunctionalInterface
    public interface Edit {
        /** @throws IOException to leave the file as it is */
        void apply(JsonObject root) throws IOException;
    }

    private ConfigStore() {
    }

    /** The global config, without the local ones. */
    public static JukeboxConfig global() {
        return fromJson(JukeboxConfig.DEFAULT, file(globalFile()), false, warning -> {
        });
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


    /** The JSON of {@code file} in the cache, read the first time; an empty object if it is missing or cannot be read. */
    public static JsonObject file(Path file) {
        JsonObject cached = FILES.get(file);
        if (cached != null) {
            return cached;
        }
        reload(file);
        return FILES.getOrDefault(file, new JsonObject());
    }

    /**
     * Reads {@code file} into the cache again, with its warnings in the log.
     * @return the number of warnings, or -1 if it could not be read
     */
    public static int reload(Path file) {
        if (!Files.exists(file)) {
            FILES.put(file, new JsonObject());
            return 0;
        }
        JsonElement root;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(reader);
        } catch (IOException | JsonParseException e) {
            JukeboxMod.LOGGER.error("Could not read {}, ignoring it", file, e);
            FILES.put(file, new JsonObject());
            return -1;
        }
        int[] warnings = {0};
        fromJson(JukeboxConfig.DEFAULT, root, !file.equals(globalFile()), warning -> {
            warnings[0]++;
            JukeboxMod.LOGGER.warn("{}: {}", file, warning);
        });
        if (root instanceof JsonObject object) {
            FILES.put(file, object);
        } else {
            FILES.put(file, new JsonObject());
        }
        JukeboxMod.LOGGER.info("Read the config {}", file);
        return warnings[0];
    }

    /** Writes the global file with the defaults if it is missing, then reads it. */
    public static void load() {
        Path file = globalFile();
        if (!Files.exists(file)) {
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, GSON.toJson(toJson(JukeboxConfig.DEFAULT)) + "\n", StandardCharsets.UTF_8);
                JukeboxMod.LOGGER.info("Wrote the default config to {}", file);
            } catch (IOException e) {
                JukeboxMod.LOGGER.error("Could not write the default config to {}", file, e);
            }
        }
        reload(file);
    }

    /**
     * Reads {@code file} from the disk, changes it with {@code edit}, writes it and puts it in the cache.
     * A missing file is made with {@code version}, and {@code identity} if given.
     * @throws IOException if the file cannot be read or written, is not a JSON object, has another {@code version},
     *                     or {@code edit} refuses
     */
    public static void edit(Path file, @Nullable String identity, Edit edit) throws IOException {
        synchronized (EDIT_LOCK) {
            JsonObject root;
            if (Files.exists(file)) {
                JsonElement element;
                try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                    element = JsonParser.parseReader(reader);
                } catch (JsonParseException e) {
                    throw new IOException("not valid JSON: " + e.getMessage(), e);
                }
                if (!(element instanceof JsonObject object)) {
                    throw new IOException("not a JSON object");
                }
                JsonElement version = object.get("version");
                if (version != null && !version.isJsonNull() && !(version instanceof JsonPrimitive primitive && primitive.isNumber() && primitive.getAsDouble() == JukeboxConfig.VERSION)) {
                    throw new IOException("version " + version + " is not supported");
                }
                root = object;
            } else {
                root = new JsonObject();
                root.addProperty("version", JukeboxConfig.VERSION);
                if (identity != null) {
                    root.addProperty(IDENTITY_KEY, identity);
                }
            }
            edit.apply(root);
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(root) + "\n", StandardCharsets.UTF_8);
            FILES.put(file, root);
        }
    }

    /**
     * The object at {@code path} under {@code root}, made if missing.
     * @throws IOException if something else is there
     */
    static JsonObject object(JsonObject root, String... path) throws IOException {
        JsonObject object = root;
        for (int i = 0; i < path.length; i++) {
            JsonElement child = object.get(path[i]);
            if (child == null || child.isJsonNull()) {
                JsonObject created = new JsonObject();
                object.add(path[i], created);
                object = created;
            } else if (child instanceof JsonObject childObject) {
                object = childObject;
            } else {
                throw new IOException(String.join(".", Arrays.copyOf(path, i + 1)) + " is not an object");
            }
        }
        return object;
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
