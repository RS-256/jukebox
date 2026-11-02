package net.rs256.jukebox.listener;

import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Listeners by id, flash scope only: nothing is written to a file, and {@link #clear()} drops them
 * when the next recording ends. Keeps the order of registration.
 */
public final class ListenerRegistry {
    private static final int MAX_ID_LENGTH = 64;
    private static final int MAX_ID_NUMBER = 9999;
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]{1," + MAX_ID_LENGTH + "}");
    private static final Pattern INVALID_ID_CHARACTER = Pattern.compile("[^a-z0-9_.-]");
    /** {@code camera} is kept for the client recording's camera listener. */
    private static final Set<String> RESERVED_IDS = Set.of("camera");

    private final Map<String, ListenerDefinition> listeners = new LinkedHashMap<>();
    private final Set<String> disabled = new HashSet<>();

    /** {@code [a-z0-9_.-]{1,64}} and not reserved. */
    public static boolean isValidId(String id) {
        return ID.matcher(id).matches() && !RESERVED_IDS.contains(id);
    }

    /**
     * A valid id that is not registered yet, made from {@code name}: lowercased, other characters replaced
     * by {@code _}, then {@code -2}, {@code -3}... appended while it is taken or reserved.
     *
     * @throws IllegalStateException if every number up to {@link #MAX_ID_NUMBER} is taken. <- Does that situation even exist? w
     */
    public String uniqueId(String name) {
        String base = INVALID_ID_CHARACTER.matcher(name.toLowerCase(Locale.ROOT)).replaceAll("_");
        if (base.isEmpty()) {
            base = "listener";
        }
        if (base.length() > MAX_ID_LENGTH) {
            base = base.substring(0, MAX_ID_LENGTH);
        }
        if (isValidId(base) && !this.listeners.containsKey(base)) {
            return base;
        }
        for (int number = 2; number <= MAX_ID_NUMBER; number++) {
            String suffix = "-" + number;
            String id = base.substring(0, Math.min(base.length(), MAX_ID_LENGTH - suffix.length())) + suffix;
            if (isValidId(id) && !this.listeners.containsKey(id)) {
                return id;
            }
        }
        throw new IllegalStateException("no free listener id for: " + name);
    }

    /**
     * @throws IllegalArgumentException if {@code id} is not valid
     * @throws IllegalStateException    if {@code id} is already registered
     */
    public void add(String id, ListenerDefinition definition) {
        if (!isValidId(id)) {
            throw new IllegalArgumentException("invalid listener id: " + id);
        }
        if (this.listeners.containsKey(id)) {
            throw new IllegalStateException("listener already exists: " + id);
        }
        this.listeners.put(id, definition);
    }

    /** @return false if nothing was registered as {@code id} */
    public boolean remove(String id) {
        this.disabled.remove(id);
        return this.listeners.remove(id) != null;
    }

    /**
     * Keeps the position in the order and whether it is enabled.
     * @return false if nothing was registered as {@code id}
     */
    public boolean replace(String id, ListenerDefinition definition) {
        return this.listeners.replace(id, definition) != null;
    }

    /** @return false if nothing was registered as {@code id} */
    public boolean toggleEnabled(String id, boolean enabled) {
        if (!this.listeners.containsKey(id)) {
            return false;
        }
        if (enabled) {
            this.disabled.remove(id);
        } else {
            this.disabled.add(id);
        }
        return true;
    }

    public boolean isEnabled(String id) {
        return this.listeners.containsKey(id) && !this.disabled.contains(id);
    }

    public boolean contains(ListenerDefinition definition) {
        return this.listeners.containsValue(definition);
    }

    public @Nullable ListenerDefinition get(String id) {
        return this.listeners.get(id);
    }

    /** Read-only view in registration order. */
    public Map<String, ListenerDefinition> listeners() {
        return Collections.unmodifiableMap(this.listeners);
    }

    /** A copy without the disabled ones, in registration order. */
    public Map<String, ListenerDefinition> enabledListeners() {
        Map<String, ListenerDefinition> enabled = new LinkedHashMap<>(this.listeners);
        enabled.keySet().removeAll(this.disabled);
        return enabled;
    }

    public void clear() {
        this.listeners.clear();
        this.disabled.clear();
    }
}
