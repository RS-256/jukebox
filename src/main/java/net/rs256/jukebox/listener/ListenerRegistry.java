package net.rs256.jukebox.listener;

import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Listeners by id in three {@link Scope}s. For each id the highest scope that has it is the one in effect.
 * Only {@link Scope#FLASH} lives here alone: the others are copies of the config files, which their owner writes.
 * Keeps the order of registration, global first.
 */
public final class ListenerRegistry {
    private static final int MAX_ID_LENGTH = 64;
    private static final int MAX_ID_NUMBER = 9999;
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]{1," + MAX_ID_LENGTH + "}");
    private static final Pattern INVALID_ID_CHARACTER = Pattern.compile("[^a-z0-9_.-]");
    /** {@code camera} is kept for the client recording's camera listener. */
    private static final Set<String> RESERVED_IDS = Set.of("camera");

    /** Lowest first: a higher scope wins over a lower one with the same id. */
    public enum Scope {
        /** {@code config/jukebox/jukebox.json} */
        GLOBAL,
        /** {@code config/jukebox/world/<level id>.json} */
        LOCAL,
        /** not written anywhere, dropped when the next recording ends */
        FLASH;

        /** the name in commands and messages */
        public String id() {
            return this.name().toLowerCase(Locale.ROOT);
        }
    }

    public record Entry(ListenerDefinition definition, boolean enabled) {
        public Entry withDefinition(ListenerDefinition definition) {
            return new Entry(definition, this.enabled);
        }

        public Entry withEnabled(boolean enabled) {
            return new Entry(this.definition, enabled);
        }
    }

    private final Map<Scope, Map<String, Entry>> scopes = new EnumMap<>(Scope.class);

    public ListenerRegistry() {
        for (Scope scope : Scope.values()) {
            this.scopes.put(scope, new LinkedHashMap<>());
        }
    }

    /** {@code [a-z0-9_.-]{1,64}} and not reserved. */
    public static boolean isValidId(String id) {
        return ID.matcher(id).matches() && !RESERVED_IDS.contains(id);
    }

    /**
     * A valid id that no scope has yet, made from {@code name}: lowercased, other characters replaced
     * by {@code _}, then {@code -2}, {@code -3}... appended while it is taken or reserved.
     *
     * @throws IllegalStateException if every number up to {@link #MAX_ID_NUMBER} is taken. Only a loop bound:
     *                               that many listeners from one name are not expected.
     */
    public String uniqueId(String name) {
        String base = INVALID_ID_CHARACTER.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("_");
        if (base.isEmpty()) {
            base = "listener";
        }
        if (base.length() > MAX_ID_LENGTH) {
            base = base.substring(0, MAX_ID_LENGTH);
        }
        if (isValidId(base) && this.scopeOf(base) == null) {
            return base;
        }
        for (int number = 2; number <= MAX_ID_NUMBER; number++) {
            String suffix = "-" + number;
            String id = base.substring(0, Math.min(base.length(), MAX_ID_LENGTH - suffix.length())) + suffix;
            if (isValidId(id) && this.scopeOf(id) == null) {
                return id;
            }
        }
        throw new IllegalStateException("no free listener id for: " + name);
    }

    /** Replaces everything in {@code scope}, keeping the order of {@code entries}. */
    public void load(Scope scope, Map<String, Entry> entries) {
        Map<String, Entry> map = this.scopes.get(scope);
        map.clear();
        map.putAll(entries);
    }

    /**
     * Adds to {@code scope}, or replaces there keeping the position in the order.
     * @throws IllegalArgumentException if {@code id} is not valid
     */
    public void put(Scope scope, String id, Entry entry) {
        if (!isValidId(id)) {
            throw new IllegalArgumentException("invalid listener id: " + id);
        }
        this.scopes.get(scope).put(id, entry);
    }

    /** @return false if {@code scope} did not have {@code id} */
    public boolean remove(Scope scope, String id) {
        return this.scopes.get(scope).remove(id) != null;
    }

    /** The highest scope that has {@code id}, or null. */
    public @Nullable Scope scopeOf(String id) {
        Scope found = null;
        for (Scope scope : Scope.values()) {
            if (this.scopes.get(scope).containsKey(id)) {
                found = scope;
            }
        }
        return found;
    }

    /** The entry in effect, or null. */
    public @Nullable Entry get(String id) {
        Scope scope = this.scopeOf(id);
        if (scope == null) {
            return null;
        }
        return this.scopes.get(scope).get(id);
    }

    public @Nullable Entry get(Scope scope, String id) {
        return this.scopes.get(scope).get(id);
    }

    /** Read-only view of one scope, in registration order. */
    public Map<String, Entry> entries(Scope scope) {
        return Collections.unmodifiableMap(this.scopes.get(scope));
    }

    /** A copy of the entries in effect, global first; an id keeps its place from the lowest scope that has it. */
    public Map<String, Entry> merged() {
        Map<String, Entry> merged = new LinkedHashMap<>();
        for (Scope scope : Scope.values()) {
            merged.putAll(this.scopes.get(scope));
        }
        return merged;
    }

    /** A copy of the enabled listeners in effect, in the order of {@link #merged()}. */
    public Map<String, ListenerDefinition> enabledListeners() {
        Map<String, ListenerDefinition> enabled = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> entry : this.merged().entrySet()) {
            if (entry.getValue().enabled()) {
                enabled.put(entry.getKey(), entry.getValue().definition());
            }
        }
        return enabled;
    }

    /** Whether a listener in effect, enabled or not, has {@code definition}. */
    public boolean contains(ListenerDefinition definition) {
        for (Entry entry : this.merged().values()) {
            if (entry.definition().equals(definition)) {
                return true;
            }
        }
        return false;
    }

    public void clearFlash() {
        this.scopes.get(Scope.FLASH).clear();
    }
}
