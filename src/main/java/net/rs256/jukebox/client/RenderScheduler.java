package net.rs256.jukebox.client;

import com.mojang.blaze3d.audio.ListenerTransform;
import net.minecraft.client.Options;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.audio.WavFormat;
import net.rs256.jukebox.audio.WavWriter;
import net.rs256.jukebox.disc.DiscContainer;
import net.rs256.jukebox.disc.DiscReader;
import net.rs256.jukebox.disc.Header;
import net.rs256.jukebox.disc.JukeboxEvent;
import net.rs256.jukebox.disc.TickRecord;
import net.rs256.jukebox.listener.ListenerDefinition;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.lwjgl.BufferUtils;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Renders a {@code .disc} into a wav through the sound engine on the loopback device, one jukebox tick per
 * {@link #step()}. A tick lasts the recorded {@code nspt}, and its sample count is accumulated as a double so the
 * rounding never drifts. After the last tick it goes on until nothing plays, at most {@code tailMaxMs}.
 * <p>
 * Only what the listener would have received plays (SPEC 3.2): a broadcast sound within its range of the
 * listener's feet in the same dimension, like {@code PlayerList#broadcast}, and a sound or stop with
 * {@code targets} only for a {@code player} listener among them. {@code /playsound} out of range is moved next
 * to the listener at {@code minVolume}, like {@code PlaySoundCommand}.
 * Call it from the client thread.
 */
public final class RenderScheduler implements AutoCloseable {
    /**
     * @param volumes          category volumes in place of the sound options; the others are taken from the options
     *                         when the export starts
     * @param applyRangeFilter false plays every sound as recorded, {@code targets} still apply
     */
    public record Settings(
            int sampleRate,
            int channels,
            WavFormat format,
            Map<SoundSource, Float> volumes,
            int tailMaxMs,
            boolean applyRangeFilter
    ) {
        public static final Settings DEFAULT = new Settings(
                48000,
                2,
                WavFormat.PCM_F32,
                Map.of(),
                10000,
                true
        );
    }

    private final SoundManager soundManager;
    private final SoundEngineDriver driver;
    private final DiscReader ticks;
    private final WavWriter writer;
    private final Settings settings;
    private final String listenerId;
    /** null for a disc from before 0.2.0, which does not tell; {@code targets} are then ignored */
    private final @Nullable ListenerDefinition listener;
    private JukeboxEvent.ListenerEvent pose;
    private final int durationTicks;
    private final long tailMaxFrames;
    private FloatBuffer samples = BufferUtils.createFloatBuffer(0);
    private @Nullable TickRecord next;
    private int tick;
    private long nspt;
    private double exactFrames;
    private long frames;
    private long tailFrames;
    private boolean finished;
    private boolean closed;

    private RenderScheduler(SoundManager soundManager, SoundEngineDriver driver, DiscReader ticks, WavWriter writer, Settings settings, String listenerId, JukeboxEvent.ListenerEvent firstPose, Header header) throws IOException {
        this.soundManager = soundManager;
        this.driver = driver;
        this.ticks = ticks;
        this.writer = writer;
        this.settings = settings;
        this.listenerId = listenerId;
        this.listener = definition(header, listenerId);
        this.pose = firstPose;
        this.durationTicks = header.durationTicks();
        this.tailMaxFrames = (long) settings.sampleRate() * settings.tailMaxMs() / 1000L;
        this.nspt = header.timing().initialNspt();
        this.next = ticks.next();
    }

    /**
     * Enters the loopback device, loads every sound of {@code disc} and opens {@code wav}.
     * Before the listener first shows up, its first pose is used.
     * @param options the sound options, for the category volumes {@code settings} leaves out
     * @throws IllegalArgumentException if {@code disc} has no pose of {@code listenerId}, or the format is not supported
     */
    public static RenderScheduler open(SoundManager soundManager, Options options, Path disc, String listenerId, Path wav, Settings settings) throws IOException {
        Header header = DiscContainer.readHeader(disc);
        List<SoundInstance> preload = new ArrayList<>();
        Set<String> skipped = new TreeSet<>();
        JukeboxEvent.ListenerEvent firstPose = null;
        try (DiscReader reader = DiscContainer.openTicks(disc)) {
            for (TickRecord record = reader.next(); record != null; record = reader.next()) {
                for (JukeboxEvent event : record.events()) {
                    if (event instanceof JukeboxEvent.SoundEvent sound) {
                        SoundInstance instance = instance(sound);
                        if (instance != null) {
                            preload.add(instance);
                        } else {
                            skipped.add(sound.sound() + " (" + sound.category() + ")");
                        }
                    } else if (firstPose == null && event instanceof JukeboxEvent.ListenerEvent listener
                            && listener.listenerId().equals(listenerId) && listener.present()) {
                        firstPose = listener;
                    }
                }
            }
        }
        if (firstPose == null) {
            throw new IllegalArgumentException("no pose of listener " + listenerId + " in " + disc.getFileName());
        }
        if (!skipped.isEmpty()) {
            JukeboxMod.LOGGER.warn("Skipping sounds with an invalid id or category: {}", skipped);
        }

        Map<SoundSource, Float> volumes = new EnumMap<>(SoundSource.class);
        for (SoundSource source : SoundSource.values()) {
            volumes.put(source, settings.volumes().getOrDefault(source, options.getSoundSourceVolume(source)));
        }
        LoopbackHost.enter(soundManager, settings.sampleRate(), settings.channels(), volumes);
        DiscReader ticks = null;
        try {
            SoundEngineDriver driver = new SoundEngineDriver(soundManager);
            driver.preload(preload);
            driver.setListener(transform(firstPose));
            ticks = DiscContainer.openTicks(disc);
            WavWriter writer = new WavWriter(wav, settings.channels(), settings.sampleRate(), settings.format());
            try {
                return new RenderScheduler(soundManager, driver, ticks, writer, settings, listenerId, firstPose, header);
            } catch (IOException | RuntimeException e) {
                writer.close();
                throw e;
            }
        } catch (IOException | RuntimeException e) {
            if (ticks != null) {
                ticks.close();
            }
            LoopbackHost.exit(soundManager);
            throw e;
        }
    }

    /**
     * The listener to use when none is asked for: the one following {@code self}, else the first in the header,
     * else, for a disc from before 0.2.0, the first with a pose. Null when the disc has no listener at all.
     */
    public static @Nullable String defaultListener(Path disc, UUID self) throws IOException {
        Header header = DiscContainer.readHeader(disc);
        for (Header.Listener listener : header.listeners()) {
            if (listener.definition() instanceof ListenerDefinition.Player player && player.uuid().equals(self)) {
                return listener.id();
            }
        }
        if (!header.listeners().isEmpty()) {
            return header.listeners().getFirst().id();
        }
        try (DiscReader reader = DiscContainer.openTicks(disc)) {
            for (TickRecord record = reader.next(); record != null; record = reader.next()) {
                for (JukeboxEvent event : record.events()) {
                    if (event instanceof JukeboxEvent.ListenerEvent listener && listener.present()) {
                        return listener.listenerId();
                    }
                }
            }
        }
        return null;
    }

    /** The jukebox tick rendered next; past {@link #durationTicks()} while the tail is rendered. */
    public int tick() {
        return this.tick;
    }

    public int durationTicks() {
        return this.durationTicks;
    }

    public boolean isFinished() {
        return this.finished;
    }

    /**
     * Renders the next jukebox tick, or one tick of the tail.
     * @return false once everything is written; {@link #close()} still has to be called
     */
    public boolean step() throws IOException {
        if (this.finished) {
            return false;
        }
        if (this.tick <= this.durationTicks) {
            while (this.next != null && this.next.tick() <= this.tick) {
                this.apply(this.next.events());
                this.next = this.ticks.next();
            }
            this.driver.tick();
            this.render(this.framesOfTick());
            this.tick++;
            return true;
        }

        if (this.tailFrames >= this.tailMaxFrames || !this.driver.isPlaying()) {
            this.finished = true;
            return false;
        }
        long frames = Math.min(this.framesOfTick(), this.tailMaxFrames - this.tailFrames);
        this.driver.tick();
        this.render((int) frames);
        this.tailFrames += frames;
        this.tick++;
        return true;
    }

    /** Finishes the wav and goes back to the live device; the wav is cut short if {@link #step()} did not finish. */
    @Override
    public void close() throws IOException {
        if (this.closed) {
            return;
        }
        this.closed = true;
        try {
            this.ticks.close();
        } finally {
            try {
                this.writer.close();
            } finally {
                LoopbackHost.exit(this.soundManager);
            }
        }
    }

    /**
     * The listener's pose of a tick is sampled at its end, but the player moved at its start, before the sounds
     * of the tick were sent, so the pose is applied first.
     */
    private void apply(List<JukeboxEvent> events) {
        for (JukeboxEvent event : events) {
            // while the target is gone the last pose stays
            if (event instanceof JukeboxEvent.ListenerEvent listener && listener.listenerId().equals(this.listenerId) && listener.present()) {
                this.pose = listener;
                this.driver.setListener(transform(listener));
            }
        }
        for (JukeboxEvent event : events) {
            switch (event) {
                case JukeboxEvent.SoundEvent sound -> {
                    SoundInstance instance = this.receive(sound);
                    if (instance != null) {
                        this.driver.play(instance);
                    }
                }
                case JukeboxEvent.StopEvent stop -> {
                    if (stop.targets() != null && !this.isTarget(stop.targets())) {
                        continue;
                    }
                    Identifier sound = null;
                    if (stop.sound() != null) {
                        sound = Identifier.tryParse(stop.sound());
                    }
                    SoundSource category = null;
                    if (stop.category() != null) {
                        category = category(stop.category());
                    }
                    if ((stop.sound() == null || sound != null) && (stop.category() == null || category != null)) {
                        this.driver.stop(sound, category);
                    }
                }
                case JukeboxEvent.ListenerEvent listener -> {
                }
                case JukeboxEvent.TimingEvent timing -> {
                    if (timing.nspt() != null) {
                        this.nspt = timing.nspt();
                    }
                }
            }
        }
    }

    /** What the listener receives of {@code sound}, or null. */
    private @Nullable SoundInstance receive(JukeboxEvent.SoundEvent sound) {
        if (sound.targets() != null) {
            if (!this.isTarget(sound.targets())) {
                return null;
            }
            if (sound.minVolume() == null || !this.settings.applyRangeFilter()) {
                // sent to the player as it is: the server already picked the receivers and the position
                return instance(sound, sound.x(), sound.y(), sound.z(), sound.volume());
            }
            return this.playSoundCommand(sound, sound.minVolume());
        }
        if (this.settings.applyRangeFilter()) {
            double range = sound.range();
            if (!this.pose.dimension().equals(sound.dimension()) || this.distanceSquared(sound) >= range * range) {
                return null;
            }
        }
        return instance(sound);
    }

    /** {@code PlaySoundCommand#playSound}: out of range, 2 blocks from the player at {@code minVolume}, or nothing. */
    private @Nullable SoundInstance playSoundCommand(JukeboxEvent.SoundEvent sound, float minVolume) {
        if (!this.pose.dimension().equals(sound.dimension())) {
            return null;
        }
        double range = sound.range();
        double distanceSquared = this.distanceSquared(sound);
        if (distanceSquared <= range * range) {
            return instance(sound, sound.x(), sound.y(), sound.z(), sound.volume());
        }
        if (minVolume <= 0.0f) {
            return null;
        }
        double distance = Math.sqrt(distanceSquared);
        double feetY = this.feetY();
        return instance(
                sound,
                this.pose.x() + (sound.x() - this.pose.x()) / distance * 2.0,
                feetY + (sound.y() - feetY) / distance * 2.0,
                this.pose.z() + (sound.z() - this.pose.z()) / distance * 2.0,
                minVolume
        );
    }

    /** From the listener's feet, or its eyes when the disc does not tell how high they are. */
    private double distanceSquared(JukeboxEvent.SoundEvent sound) {
        double dx = sound.x() - this.pose.x();
        double dy = sound.y() - this.feetY();
        double dz = sound.z() - this.pose.z();
        return dx * dx + dy * dy + dz * dz;
    }

    private double feetY() {
        if (this.pose.eyeHeight() != null) {
            return this.pose.y() - this.pose.eyeHeight();
        } else {
            return this.pose.y();
        }
    }

    /** A fixed position is nobody; a listener the disc does not describe takes everything. */
    private boolean isTarget(List<UUID> targets) {
        return switch (this.listener) {
            case ListenerDefinition.Player player -> targets.contains(player.uuid());
            case ListenerDefinition.Position position -> false;
            case null -> true;
        };
    }

    private static @Nullable ListenerDefinition definition(Header header, String listenerId) {
        for (Header.Listener listener : header.listeners()) {
            if (listener.id().equals(listenerId)) {
                return listener.definition();
            }
        }
        return null;
    }

    private int framesOfTick() {
        this.exactFrames += (double) this.settings.sampleRate() * this.nspt / 1.0e9;
        long end = (long) Math.floor(this.exactFrames);
        int frames = (int) (end - this.frames);
        this.frames = end;
        return frames;
    }

    private void render(int frames) throws IOException {
        int size = frames * this.settings.channels();
        if (this.samples.capacity() < size) {
            this.samples = BufferUtils.createFloatBuffer(size);
        }
        this.samples.clear().limit(size);
        this.driver.render(this.samples, frames);
        this.writer.writeSamples(this.samples);
    }

    /** null for an id or category this game does not know */
    private static @Nullable SoundInstance instance(JukeboxEvent.SoundEvent sound) {
        return instance(sound, sound.x(), sound.y(), sound.z(), sound.volume());
    }

    private static @Nullable SoundInstance instance(JukeboxEvent.SoundEvent sound, double x, double y, double z, float volume) {
        Identifier id = Identifier.tryParse(sound.sound());
        SoundSource category = category(sound.category());
        if (id == null || category == null) {
            return null;
        }
        return new SimpleSoundInstance(
                id, category, volume, sound.pitch(), RandomSource.create(sound.seed()),
                false, 0, SoundInstance.Attenuation.LINEAR, x, y, z, false
        );
    }

    private static @Nullable SoundSource category(String name) {
        for (SoundSource category : SoundSource.values()) {
            if (category.getName().equals(name)) {
                return category;
            }
        }
        return null;
    }

    /** {@code Camera#setRotation}: roll is always 0, so {@code [yaw, pitch]} gives forward and up exactly. */
    private static ListenerTransform transform(JukeboxEvent.ListenerEvent listener) {
        Quaternionf rotation = new Quaternionf().rotationYXZ(
                (float) Math.PI - listener.yaw() * ((float) Math.PI / 180.0f),
                -listener.pitch() * ((float) Math.PI / 180.0f),
                0.0f
        );
        return new ListenerTransform(
                new Vec3(listener.x(), listener.y(), listener.z()),
                new Vec3(new Vector3f(0.0f, 0.0f, -1.0f).rotate(rotation)),
                new Vec3(new Vector3f(0.0f, 1.0f, 0.0f).rotate(rotation))
        );
    }
}
