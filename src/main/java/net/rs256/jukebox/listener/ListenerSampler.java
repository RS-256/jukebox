package net.rs256.jukebox.listener;

import net.rs256.jukebox.disc.JukeboxEvent;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Turns listener poses into {@code listener} events, once per jukebox tick. A pose is written when it is
 * the first one or when it moved or turned past the {@link Thresholds} from the last written pose.
 * so small difference is written once it adds up and a pose that does not change is written once.
 * <p>
 * {@code player} listener whose target is not found writes {@code present = false} once, with its last
 * pose, and is written again as soon as it is found. A target never found writes anything.
 * Kept free of Minecraft classes: players are looked up through {@link PlayerLookup}.
 */
public final class ListenerSampler {
    /**
     * @param minMove  blocks
     * @param minAngle degrees, for yaw and pitch each
     */
    public record Thresholds(double minMove, float minAngle) {
        public static final Thresholds DEFAULT = new Thresholds(0.01f, 0.1f);
    }

    /**
     * eye position, {@code yaw, pitch} in degrees
     * @param eyeHeight height of the eyes above the feet, null for a fixed position
     */
    public record Pose(String dimension, double x, double y, double z, float yaw, float pitch, @Nullable Float eyeHeight) {
    }

    @FunctionalInterface
    public interface PlayerLookup {
        /** The pose of the online player, or null. */
        @Nullable Pose find(UUID uuid);
    }

    private static final class State {
        private final ListenerDefinition definition;
        private @Nullable Pose last;
        private boolean present;

        private State(ListenerDefinition definition) {
            this.definition = definition;
        }
    }

    private final Thresholds thresholds;
    private final Map<String, State> states = new HashMap<>();
    private final Map<String, ListenerDefinition> recorded = new LinkedHashMap<>();

    public ListenerSampler(Thresholds thresholds) {
        this.thresholds = thresholds;
    }

    /**
     * Samples every listener once. A listener that was removed or redefined starts over.
     * @return events in the order of {@code listeners}
     */
    public List<JukeboxEvent.ListenerEvent> sample(Map<String, ListenerDefinition> listeners, PlayerLookup lookup) {
        this.states.entrySet().removeIf(entry -> !entry.getValue().definition.equals(listeners.get(entry.getKey())));
        List<JukeboxEvent.ListenerEvent> events = new ArrayList<>();

        for (Map.Entry<String, ListenerDefinition> entry : listeners.entrySet()) {
            State state = this.states.computeIfAbsent(entry.getKey(), id -> new State(entry.getValue()));
            Pose pose = resolve(entry.getValue(), lookup);

            if (pose == null) {
                if (state.present) {
                    state.present = false;
                    events.add(event(entry.getKey(), state.last, false));
                }
            } else if (!state.present || this.shouldWrite(state.last, pose)) {
                state.last = pose;
                state.present = true;
                this.recorded.put(entry.getKey(), entry.getValue());
                events.add(event(entry.getKey(), pose, true));
            }
        }
        return events;
    }

    /** Every listener with at least one pose written, as it was last defined, in the order first written. */
    public Map<String, ListenerDefinition> recorded() {
        return Collections.unmodifiableMap(this.recorded);
    }

    private boolean shouldWrite(@Nullable Pose last, Pose pose) {
        if (last == null || !last.dimension().equals(pose.dimension()) || !Objects.equals(last.eyeHeight(), pose.eyeHeight())) {
            return true;
        }

        double dx = pose.x() - last.x();
        double dy = pose.y() - last.y();
        double dz = pose.z() - last.z();

        return dx * dx + dy * dy + dz * dz >= this.thresholds.minMove() * this.thresholds.minMove()
                || angleBetween(pose.yaw(), last.yaw()) >= this.thresholds.minAngle()
                || Math.abs(pose.pitch() - last.pitch()) >= this.thresholds.minAngle();
    }

    private static @Nullable Pose resolve(ListenerDefinition definition, PlayerLookup lookup) {
        return switch (definition) {
            case ListenerDefinition.Player player -> lookup.find(player.uuid());
            case ListenerDefinition.Position position -> new Pose(
                    position.dimension(), position.x(), position.y(), position.z(), position.yaw(), position.pitch(), null
            );
        };
    }

    /** The smaller angle between two directions in degrees, {@code [0, 180]}: 179.95 and -179.99 are 0.06 apart. */
    private static float angleBetween(float a, float b) {
        float d = Math.abs(a - b) % 360.0f;
        return Math.min(d, 360.0f - d);
    }

    private static JukeboxEvent.ListenerEvent event(String id, Pose pose, boolean present) {
        return new JukeboxEvent.ListenerEvent(id, pose.dimension(), pose.x(), pose.y(), pose.z(), pose.yaw(), pose.pitch(), pose.eyeHeight(), present);
    }
}
