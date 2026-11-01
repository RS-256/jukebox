package net.rs256.jukebox.listener;

import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Listeners by id, flash scope only: nothing is written to a file, and {@link #clear()} drops them
 * when the next recording ends. Keeps the order of registration.
 */
public final class ListenerRegistry {
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]{1,64}");
    /** {@code camera} is kept for the client recording's camera listener. */
    private static final Set<String> RESERVED_IDS = Set.of("camera");

    private final Map<String, ListenerDefinition> listeners = new LinkedHashMap<>();

    /** {@code [a-z0-9_.-]{1,64}} and not reserved. */
    public static boolean isValidId(String id) {
        return ID.matcher(id).matches() && !RESERVED_IDS.contains(id);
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
        return this.listeners.remove(id) != null;
    }

    public @Nullable ListenerDefinition get(String id) {
        return this.listeners.get(id);
    }

    /** Read-only view in registration order. */
    public Map<String, ListenerDefinition> listeners() {
        return Collections.unmodifiableMap(this.listeners);
    }

    public void clear() {
        this.listeners.clear();
    }
}
