package net.rs256.jukebox.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraft.sounds.SoundSource;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The config of one side, the server or the client: the global file, the local file over it, and the flash values
 * over both, which are kept only here and dropped by {@link #consumeFlash} once a recording or export used them.
 * The files are read through the cache of {@link ConfigStore}, so a change made by the other side shows at once.
 */
public final class ConfigLayers {
    private volatile @Nullable Path localFile;
    private volatile @Nullable String localIdentity;
    /** never changed once set: a change sets a new map */
    private volatile Map<String, JsonElement> flash = Map.of();

    /**
     * @param localFile     the local file, or null where there is none
     * @param localIdentity written into the local file when it is made, or null
     */
    public ConfigLayers(@Nullable Path localFile, @Nullable String localIdentity) {
        this.localFile = localFile;
        this.localIdentity = localIdentity;
    }

    /** Changes the local file and keeps the flash values. */
    public void setLocal(@Nullable Path localFile, @Nullable String localIdentity) {
        this.localFile = localFile;
        this.localIdentity = localIdentity;
    }

    /** The file of {@code scope}, or null for flash and for a missing local file. */
    public @Nullable Path file(ConfigScope scope) {
        return switch (scope) {
            case GLOBAL -> ConfigStore.globalFile();
            case LOCAL -> this.localFile;
            case FLASH -> null;
        };
    }

    /** Reads the global and the local file again. @return the number of warnings, a file that cannot be read counting 1 */
    public int reload() {
        int problems = count(ConfigStore.reload(ConfigStore.globalFile()));
        Path local = this.localFile;
        if (local != null) {
            problems += count(ConfigStore.reload(local));
        }
        return problems;
    }

    private static int count(int warnings) {
        if (warnings < 0) {
            return 1;
        }
        return warnings;
    }

    /** Every scope on the defaults. */
    public JukeboxConfig effective() {
        return this.upTo(ConfigScope.FLASH);
    }

    /** The defaults with the scopes up to {@code scope} over them, or the defaults alone for null. */
    public JukeboxConfig upTo(@Nullable ConfigScope scope) {
        JukeboxConfig config = JukeboxConfig.DEFAULT;
        if (scope == null) {
            return config;
        }
        for (ConfigScope layer : ConfigScope.values()) {
            config = ConfigStore.fromJson(config, this.json(layer), layer == ConfigScope.LOCAL, warning -> {
            });
            if (layer == scope) {
                break;
            }
        }
        return config;
    }

    /** The scopes under {@code scope} on the defaults. */
    public JukeboxConfig below(ConfigScope scope) {
        if (scope.ordinal() == 0) {
            return JukeboxConfig.DEFAULT;
        }
        return this.upTo(ConfigScope.values()[scope.ordinal() - 1]);
    }

    private JsonObject json(ConfigScope scope) {
        if (scope == ConfigScope.FLASH) {
            return toObject(this.flash);
        }
        Path file = this.file(scope);
        if (file == null) {
            return new JsonObject();
        }
        return ConfigStore.file(file);
    }

    /** The values set in {@code scope} by {@link ConfigKeys#LEAVES}, in that order. */
    public Map<String, JsonElement> leaves(ConfigScope scope) {
        if (scope == ConfigScope.FLASH) {
            return this.flash;
        }
        Map<String, JsonElement> leaves = new LinkedHashMap<>();
        JsonObject root = this.json(scope);
        for (String key : ConfigKeys.LEAVES) {
            JsonElement value = get(root, key);
            if (value != null && (!value.isJsonNull() || key.equals(ConfigKeys.VOLUMES))) {
                leaves.put(key, value);
            }
        }
        return leaves;
    }

    /** The highest scope that sets {@code leaf}, or null when it has the default. */
    public @Nullable ConfigScope source(String leaf) {
        ConfigScope found = null;
        for (ConfigScope scope : ConfigScope.values()) {
            if (this.leaves(scope).containsKey(leaf)) {
                found = scope;
            }
        }
        return found;
    }

    /** The value in effect of {@code leaf}, as in the file. */
    public JsonElement value(String leaf) {
        JsonElement value = get(ConfigStore.toJson(this.effective()), leaf);
        return Objects.requireNonNullElse(value, JsonNull.INSTANCE);
    }

    /**
     * Sets {@code key} in {@code scope}. {@code export.volumes.<category>} starts from the volumes of the scope, or
     * when it has none, from the volumes in effect under it.
     * @throws ConfigException if the key is unknown, the value is wrong, or there is no local file
     * @throws IOException     if the file cannot be written
     */
    public void set(ConfigScope scope, String key, JsonElement value) throws ConfigException, IOException {
        String leaf;
        JsonElement leafValue;
        SoundSource category = ConfigKeys.category(key);
        if (category != null) {
            leaf = ConfigKeys.VOLUMES;
            JsonObject volumes;
            if (this.leaves(scope).get(ConfigKeys.VOLUMES) instanceof JsonObject own) {
                volumes = own.deepCopy();
            } else {
                volumes = new JsonObject();
                Map<SoundSource, Float> under = this.below(scope).export().volumes();
                if (under != null) {
                    for (Map.Entry<SoundSource, Float> volume : under.entrySet()) {
                        volumes.addProperty(volume.getKey().getName(), volume.getValue());
                    }
                }
            }
            volumes.add(category.getName(), value);
            leafValue = volumes;
        } else if (ConfigKeys.LEAVES.contains(key)) {
            leaf = key;
            leafValue = value;
            if (value.isJsonNull() && !key.equals(ConfigKeys.VOLUMES)) {
                throw new ConfigException(key + ": null is only for " + ConfigKeys.VOLUMES + "; use reset to remove a key");
            }
        } else {
            throw new ConfigException("unknown key: " + key);
        }
        List<String> warnings = new ArrayList<>();
        ConfigStore.fromJson(JukeboxConfig.DEFAULT, toObject(Map.of(leaf, leafValue)), false, warnings::add);
        if (!warnings.isEmpty()) {
            throw new ConfigException(warnings.getFirst());
        }
        this.write(scope, Map.of(leaf, leafValue), List.of());
    }

    /**
     * Removes {@code key} from {@code scope}, so the value under it is used again.
     * @return false if {@code scope} does not set it
     * @throws ConfigException if the key is unknown or there is no local file
     * @throws IOException     if the file cannot be written
     */
    public boolean reset(ConfigScope scope, String key) throws ConfigException, IOException {
        SoundSource category = ConfigKeys.category(key);
        if (category != null) {
            if (!(this.leaves(scope).get(ConfigKeys.VOLUMES) instanceof JsonObject own) || !own.has(category.getName())) {
                return false;
            }
            JsonObject volumes = own.deepCopy();
            volumes.remove(category.getName());
            this.write(scope, Map.of(ConfigKeys.VOLUMES, volumes), List.of());
            return true;
        }
        if (!ConfigKeys.LEAVES.contains(key)) {
            throw new ConfigException("unknown key: " + key);
        }
        if (!this.leaves(scope).containsKey(key)) {
            return false;
        }
        this.write(scope, Map.of(), List.of(key));
        return true;
    }

    /**
     * Moves every flash value into {@code scope}.
     * @return how many were moved
     * @throws ConfigException if {@code scope} is flash, or there is no local file
     * @throws IOException     if the file cannot be written; flash is then left as it is
     */
    public int save(ConfigScope scope) throws ConfigException, IOException {
        if (scope == ConfigScope.FLASH) {
            throw new ConfigException("flash cannot be saved to itself");
        }
        Map<String, JsonElement> values = this.flash;
        if (values.isEmpty()) {
            return 0;
        }
        this.write(scope, values, List.of());
        this.consumeFlash(values);
        return values.size();
    }

    /** The flash values now, to give back to {@link #consumeFlash} when what used them ends. */
    public Map<String, JsonElement> flash() {
        return this.flash;
    }

    /** Drops the flash values that are still as in {@code used}; ones set since stay for the next time. */
    public synchronized void consumeFlash(Map<String, JsonElement> used) {
        Map<String, JsonElement> left = new LinkedHashMap<>(this.flash);
        for (Map.Entry<String, JsonElement> value : used.entrySet()) {
            if (value.getValue().equals(left.get(value.getKey()))) {
                left.remove(value.getKey());
            }
        }
        this.flash = Collections.unmodifiableMap(left);
    }

    private synchronized void write(ConfigScope scope, Map<String, JsonElement> put, List<String> remove) throws ConfigException, IOException {
        if (scope == ConfigScope.FLASH) {
            Map<String, JsonElement> flash = new LinkedHashMap<>(this.flash);
            for (String key : remove) {
                flash.remove(key);
            }
            for (Map.Entry<String, JsonElement> value : put.entrySet()) {
                flash.put(value.getKey(), value.getValue().deepCopy());
            }
            Map<String, JsonElement> ordered = new LinkedHashMap<>();
            for (String key : ConfigKeys.LEAVES) {
                if (flash.containsKey(key)) {
                    ordered.put(key, flash.get(key));
                }
            }
            this.flash = Collections.unmodifiableMap(ordered);
            return;
        }
        Path file = this.file(scope);
        if (file == null) {
            throw new ConfigException("there is no local config here");
        }
        String identity = null;
        if (scope == ConfigScope.LOCAL) {
            identity = this.localIdentity;
        }
        ConfigStore.edit(file, identity, root -> {
            for (String key : remove) {
                int dot = key.lastIndexOf('.');
                JsonElement parent = get(root, key.substring(0, dot));
                if (parent instanceof JsonObject object) {
                    object.remove(key.substring(dot + 1));
                }
            }
            for (Map.Entry<String, JsonElement> value : put.entrySet()) {
                int dot = value.getKey().lastIndexOf('.');
                JsonObject parent = ConfigStore.object(root, value.getKey().substring(0, dot).split("\\."));
                parent.add(value.getKey().substring(dot + 1), value.getValue().deepCopy());
            }
        });
    }

    /** The element at the dotted {@code key} under {@code root}, or null. */
    private static @Nullable JsonElement get(JsonObject root, String key) {
        JsonElement element = root;
        for (String part : key.split("\\.")) {
            if (!(element instanceof JsonObject object)) {
                return null;
            }
            element = object.get(part);
        }
        return element;
    }

    /** {@code values} by dotted key as nested objects. */
    private static JsonObject toObject(Map<String, JsonElement> values) {
        JsonObject root = new JsonObject();
        for (Map.Entry<String, JsonElement> value : values.entrySet()) {
            String[] parts = value.getKey().split("\\.");
            JsonObject parent = root;
            for (int i = 0; i < parts.length - 1; i++) {
                JsonElement child = parent.get(parts[i]);
                if (child instanceof JsonObject object) {
                    parent = object;
                } else {
                    JsonObject created = new JsonObject();
                    parent.add(parts[i], created);
                    parent = created;
                }
            }
            parent.add(parts[parts.length - 1], value.getValue());
        }
        return root;
    }
}
