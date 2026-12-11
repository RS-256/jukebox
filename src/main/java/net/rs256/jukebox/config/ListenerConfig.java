package net.rs256.jukebox.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.listener.ListenerDefinition;
import net.rs256.jukebox.listener.ListenerRegistry;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * {@code recording.listeners} of a config file, an object by id:
 * <pre>
 * "stage": {"type": "pos", "dimension": "minecraft:overworld", "pos": [0.5, 65.0, 0.5], "rot": [0.0, 0.0]},
 * "rs256": {"type": "player", "uuid": "...", "enabled": false}
 * </pre>
 * {@code rot} may be left out for {@code [0, 0]}, and {@code enabled} for true.
 * Writing changes one id in the file as it is, so the other keys and entries, wrong ones too, stay; comments do not.
 */
public final class ListenerConfig {
    private static final Set<String> PLAYER_KEYS = Set.of("type", "uuid", "enabled");
    private static final Set<String> POSITION_KEYS = Set.of("type", "dimension", "pos", "rot", "enabled");

    private ListenerConfig() {
    }

    /**
     * The listeners of {@code file}, in the order written; a wrong one is left out with a warning in the log.
     * Nothing from a file that is missing, cannot be read, or has another {@code version}.
     */
    public static Map<String, ListenerRegistry.Entry> read(Path file) {
        Map<String, ListenerRegistry.Entry> entries = new LinkedHashMap<>();
        if (!Files.exists(file)) {
            return entries;
        }
        JsonElement root;
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(reader);
        } catch (IOException | JsonParseException e) {
            JukeboxMod.LOGGER.error("Could not read the listeners of {}", file, e);
            return entries;
        }
        JsonElement listeners = listeners(root);
        if (listeners == null) {
            return entries;
        }
        Consumer<String> warnings = warning -> JukeboxMod.LOGGER.warn("{}: {}", file, warning);
        if (!listeners.isJsonObject()) {
            warnings.accept("recording.listeners: expected an object, ignored");
            return entries;
        }
        for (Map.Entry<String, JsonElement> listener : listeners.getAsJsonObject().entrySet()) {
            String key = "recording.listeners." + listener.getKey();
            if (!ListenerRegistry.isValidId(listener.getKey())) {
                warnings.accept(key + ": not a valid listener id (a-z, 0-9, _ . - up to 64 characters; camera is reserved), ignored");
                continue;
            }
            ListenerRegistry.Entry entry = entry(listener.getValue(), key, warnings);
            if (entry != null) {
                entries.put(listener.getKey(), entry);
            }
        }
        return entries;
    }

    /** {@code recording.listeners} of a readable config of this version, or null */
    private static @Nullable JsonElement listeners(JsonElement root) {
        if (!root.isJsonObject()) {
            return null;
        }
        JsonElement version = root.getAsJsonObject().get("version");
        if (version != null && !version.isJsonNull() && !(version instanceof JsonPrimitive primitive && primitive.isNumber() && primitive.getAsDouble() == JukeboxConfig.VERSION)) {
            return null;
        }
        JsonElement recording = root.getAsJsonObject().get("recording");
        if (recording == null || !recording.isJsonObject()) {
            return null;
        }
        JsonElement listeners = recording.getAsJsonObject().get("listeners");
        if (listeners == null || listeners.isJsonNull()) {
            return null;
        }
        return listeners;
    }

    private static ListenerRegistry.@Nullable Entry entry(JsonElement element, String key, Consumer<String> warnings) {
        if (!(element instanceof JsonObject object)) {
            warnings.accept(key + ": expected an object, ignored");
            return null;
        }
        boolean enabled = true;
        JsonElement enabledElement = object.get("enabled");
        if (enabledElement != null) {
            if (enabledElement instanceof JsonPrimitive primitive && primitive.isBoolean()) {
                enabled = primitive.getAsBoolean();
            } else {
                warnings.accept(key + ".enabled: expected true or false, found " + enabledElement + ", ignored");
            }
        }
        String type = string(object, "type");
        ListenerDefinition definition;
        Set<String> known;
        if (ListenerDefinition.Player.TYPE.equals(type)) {
            known = PLAYER_KEYS;
            String uuid = string(object, "uuid");
            try {
                definition = new ListenerDefinition.Player(UUID.fromString(String.valueOf(uuid)));
            } catch (IllegalArgumentException e) {
                warnings.accept(key + ": expected a uuid, found " + object.get("uuid") + ", ignored");
                return null;
            }
        } else if (ListenerDefinition.Position.TYPE.equals(type)) {
            known = POSITION_KEYS;
            String dimension = string(object, "dimension");
            double[] pos = numbers(object, "pos", 3);
            double[] rot;
            if (object.has("rot")) {
                rot = numbers(object, "rot", 2);
            } else {
                rot = new double[]{0.0, 0.0};
            }
            if (dimension == null || dimension.isEmpty() || pos == null || rot == null) {
                warnings.accept(key + ": expected \"dimension\", \"pos\": [x, y, z] and optionally \"rot\": [yaw, pitch], ignored");
                return null;
            }
            float pitch = (float) Math.max(-90.0, Math.min(90.0, rot[1]));
            definition = new ListenerDefinition.Position(dimension, pos[0], pos[1], pos[2], (float) rot[0], pitch);
        } else {
            warnings.accept(key + ".type: expected player or pos, found " + object.get("type") + ", ignored");
            return null;
        }
        for (String other : object.keySet()) {
            if (!known.contains(other)) {
                warnings.accept(key + "." + other + ": unknown key, ignored");
            }
        }
        return new ListenerRegistry.Entry(definition, enabled);
    }

    private static @Nullable String string(JsonObject object, String key) {
        if (object.get(key) instanceof JsonPrimitive primitive && primitive.isString()) {
            return primitive.getAsString();
        }
        return null;
    }

    private static double @Nullable [] numbers(JsonObject object, String key, int count) {
        if (!(object.get(key) instanceof JsonArray array) || array.size() != count) {
            return null;
        }
        double[] numbers = new double[count];
        for (int i = 0; i < count; i++) {
            if (!(array.get(i) instanceof JsonPrimitive primitive && primitive.isNumber()) || !Double.isFinite(primitive.getAsDouble())) {
                return null;
            }
            numbers[i] = primitive.getAsDouble();
        }
        return numbers;
    }

    public static JsonObject toJson(ListenerRegistry.Entry entry) {
        JsonObject json = new JsonObject();
        json.addProperty("type", entry.definition().type());
        switch (entry.definition()) {
            case ListenerDefinition.Player player -> json.addProperty("uuid", player.uuid().toString());
            case ListenerDefinition.Position position -> {
                json.addProperty("dimension", position.dimension());
                JsonArray pos = new JsonArray();
                pos.add(position.x());
                pos.add(position.y());
                pos.add(position.z());
                json.add("pos", pos);
                JsonArray rot = new JsonArray();
                rot.add(position.yaw());
                rot.add(position.pitch());
                json.add("rot", rot);
            }
        }
        if (!entry.enabled()) {
            json.addProperty("enabled", false);
        }
        return json;
    }

    /**
     * Sets {@code recording.listeners.<id>} of {@code file} to {@code entry}, or removes it when null. A missing file
     * is made with {@code version} only.
     * @throws IOException if the file cannot be read or written, is not a config of this version, or
     *                     {@code recording} or {@code recording.listeners} is not an object
     */
    public static void put(Path file, String id, ListenerRegistry.@Nullable Entry entry) throws IOException {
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
        }
        JsonObject recording = child(root, "recording", "recording");
        JsonObject listeners = child(recording, "listeners", "recording.listeners");
        if (entry == null) {
            listeners.remove(id);
        } else {
            listeners.add(id, toJson(entry));
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, ConfigStore.GSON.toJson(root) + "\n", StandardCharsets.UTF_8);
    }

    private static JsonObject child(JsonObject parent, String key, String path) throws IOException {
        JsonElement child = parent.get(key);
        if (child == null || child.isJsonNull()) {
            JsonObject created = new JsonObject();
            parent.add(key, created);
            return created;
        }
        if (child instanceof JsonObject object) {
            return object;
        }
        throw new IOException(path + " is not an object");
    }
}
