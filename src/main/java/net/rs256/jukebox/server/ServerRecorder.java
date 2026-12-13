package net.rs256.jukebox.server;

import com.google.gson.JsonElement;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.storage.LevelResource;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.config.ConfigLayers;
import net.rs256.jukebox.config.ConfigScope;
import net.rs256.jukebox.config.ConfigStore;
import net.rs256.jukebox.config.JukeboxConfig;
import net.rs256.jukebox.config.ListenerConfig;
import net.rs256.jukebox.disc.DiscContainer;
import net.rs256.jukebox.disc.DiscWriter;
import net.rs256.jukebox.disc.Header;
import net.rs256.jukebox.disc.JukeboxEvent;
import net.rs256.jukebox.listener.ListenerDefinition;
import net.rs256.jukebox.listener.ListenerRegistry;
import net.rs256.jukebox.listener.ListenerSampler;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Starts and ends server recordings. A recording streams into {@code <discDir>/.<name>.recording/}
 * and becomes {@code <discDir>/<name>.disc} on {@link #stop()}. One recording at a time per server.
 * The config is the global one with {@code world/<level id>.json} and the flash values over it, both files read again
 * when the server starts; {@code discDir} is its {@code storage.discDir} in the world directory. A recording takes the
 * config when it starts, and the flash values it took are dropped when it ends.
 * Listeners of the global and world configs are read when the server starts; flash ones are dropped when the next
 * recording ends, whether saved, canceled or failed.
 */
public final class ServerRecorder {
    public static final String DISC_EXTENSION = ".disc";
    public static final String DISC_JSON_EXTENSION = ".disc.json";
    private static final DateTimeFormatter NAME_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private static @Nullable ServerRecorder instance;

    /** @param ticks jukebox ticks recorded so far */
    public record Status(String name, Instant started, int ticks) {
    }

    /**
     * @param playerNames last seen name of every player a listener found
     * @param config      as it was when the recording started
     * @param flash       the flash config values it took, see {@link ConfigLayers#consumeFlash}
     */
    private record Recording(String name, Path recordingDir, Path disc, DiscWriter writer, TickClock clock, PacketRecorder packetRecorder, ListenerSampler listenerSampler, Map<UUID, String> playerNames, Instant started, JukeboxConfig config, Map<String, JsonElement> flash) {
    }

    private final MinecraftServer server;
    private final Path localFile;
    private final ConfigLayers layers;
    private final ListenerRegistry listeners = new ListenerRegistry();
    private @Nullable Recording recording;

    private ServerRecorder(MinecraftServer server) {
        this.server = server;
        this.localFile = ConfigStore.worldFile(ConfigStore.levelId(server));
        this.layers = new ConfigLayers(this.localFile, null);
        this.layers.reload();
        this.loadListeners();
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> instance = new ServerRecorder(server));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (instance != null) {
                instance.onShutdown();
            }
            instance = null;
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (instance != null) {
                instance.onEndTick();
            }
        });
    }

    /** The recorder of the running server. */
    public static ServerRecorder get() {
        if (instance == null) {
            throw new IllegalStateException("no server is running");
        }
        return instance;
    }

    /** The global config with the one of this world and the flash values over it. */
    public JukeboxConfig config() {
        return this.layers.effective();
    }

    public ConfigLayers configLayers() {
        return this.layers;
    }

    /**
     * Reads the global and the world config again, listeners included; flash ones stay.
     * @return the number of warnings, see {@link ConfigLayers#reload}
     */
    public int reloadConfig() {
        int problems = this.layers.reload();
        this.loadListeners();
        return problems;
    }

    private void loadListeners() {
        this.listeners.load(ConfigScope.GLOBAL, ListenerConfig.read(ConfigStore.globalFile()));
        this.listeners.load(ConfigScope.LOCAL, ListenerConfig.read(this.localFile));
    }

    /** {@code storage.discDir} of {@link #config()} in the world directory */
    private Path discDir() {
        return this.server.getWorldPath(LevelResource.ROOT).resolve(this.config().storage().discDir()).normalize();
    }

    /**
     * The file that keeps the listeners of {@code scope}.
     * @throws IllegalArgumentException for {@link ConfigScope#FLASH}, which has none
     */
    public Path listenerFile(ConfigScope scope) {
        return switch (scope) {
            case GLOBAL -> ConfigStore.globalFile();
            case LOCAL -> this.localFile;
            case FLASH -> throw new IllegalArgumentException("flash listeners are not written");
        };
    }

    public ListenerRegistry listeners() {
        return this.listeners;
    }

    public boolean isRecording() {
        return this.recording != null;
    }

    /** The packet recorder of the running recording, or null when idle or off the server thread. */
    public static @Nullable PacketRecorder packetRecorder() {
        if (instance == null || instance.recording == null || !instance.server.isSameThread()) {
            return null;
        }
        return instance.recording.packetRecorder();
    }

    /**
     * Called from {@code ServerLevel#playSeededSound} before anything is sent, so sounds nobody hears
     * are recorded too. Values are raw: no clamp, no packet quantization. Only the server thread records.
     * The packets it sends are ignored by the {@link PacketRecorder} until
     * {@link PacketRecorder#exitLevelSound()}.
     *
     * @param entity id of the entity the sound follows, or null for a positioned sound
     */
    public static void recordSound(
            ServerLevel level,
            double x, double y, double z,
            Holder<SoundEvent> sound,
            SoundSource source,
            float volume,
            float pitch,
            long seed,
            @Nullable Integer entity
    ) {
        if (instance == null || instance.recording == null || !instance.server.isSameThread()) {
            return;
        }
        instance.recording.writer().add(new JukeboxEvent.SoundEvent(
                sound.value().location().toString(),
                source.getName(),
                level.dimension().identifier().toString(),
                x, y, z,
                volume,
                pitch,
                seed,
                entity,
                null,
                null,
                sound.value().getRange(volume)
        ));
        instance.recording.packetRecorder().enterLevelSound();
    }

    public @Nullable Status status() {
        if (this.recording == null) {
            return null;
        } else {
            return new Status(this.recording.name(), this.recording.started(), this.recording.clock().tick());
        }
    }

    /** The {@code <name>} of every {@code <name><extension>} file in the disc directory, sorted. */
    public List<String> discNames(String extension) throws IOException {
        Path discDir = this.discDir();
        if (!Files.isDirectory(discDir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(discDir)) {
            return files
                    .map(file -> file.getFileName().toString())
                    .filter(file -> file.length() > extension.length() && file.endsWith(extension))
                    .map(file -> file.substring(0, file.length() - extension.length()))
                    .sorted()
                    .toList();
        }
    }

    /**
     * @return {@code <discDir>/<name><extension>}, which may not exist
     * @throws IllegalArgumentException if {@code name} is not a plain file name
     */
    public Path discPath(String name, String extension) {
        return this.resolveInDiscDir(name + extension, name);
    }

    /** {@code <world>_<yyyyMMdd-HHmmss>}, uses save folder name */
    public String defaultName() {
        Path world = this.server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        return world.getFileName() + "_" + LocalDateTime.now().format(NAME_TIME);
    }

    /**
     * @throws IllegalStateException     if a recording is already running
     * @throws IllegalArgumentException  if {@code name} is not a plain file name
     * @throws FileAlreadyExistsException if {@code <name>.disc} or its {@code .recording/} already exists
     */
    public Status start(String name) throws IOException {
        if (this.recording != null) {
            throw new IllegalStateException("already recording " + this.recording.name());
        }
        Path disc = this.discPath(name, DISC_EXTENSION);
        Path recordingDir = this.resolveInDiscDir("." + name + ".recording", name);
        if (Files.exists(disc)) {
            throw new FileAlreadyExistsException(disc.toString());
        }
        if (Files.exists(recordingDir)) {
            throw new FileAlreadyExistsException(recordingDir.toString());
        }

        Instant started = Instant.now();
        DiscWriter.Meta meta = new DiscWriter.Meta(
                Header.SOURCE_SERVER,
                started,
                SharedConstants.getCurrentVersion().name(),
                JukeboxMod.VERSION,
                this.server.getWorldData().getLevelName(),
                new Header.Timing(Header.Timing.MODE_IDEAL, Header.Timing.ACCURACY_TICK, this.server.tickRateManager().nanosecondsPerTick())
        );
        DiscWriter writer = DiscWriter.open(recordingDir, meta);
        TickClock clock = new TickClock(this.server.tickRateManager());
        writer.beginTick(clock.tick());
        writer.add(clock.initialEvent());
        Map<String, JsonElement> flash = this.layers.flash();
        JukeboxConfig config = this.config();
        this.recording = new Recording(name, recordingDir, disc, writer, clock, new PacketRecorder(writer), new ListenerSampler(config.recording().listenerUpdate()), new HashMap<>(), started, config, flash);
        JukeboxMod.LOGGER.info("Started recording {}", name);
        return new Status(name, started, clock.tick());
    }

    /**
     * Finishes the recording, packs it into {@code <name>.disc} and deletes its {@code .recording/}.
     * @return the written {@code .disc}
     * @throws IllegalStateException if nothing is being recorded
     */
    public Path stop() throws IOException {
        Recording recording = this.take();
        recording.packetRecorder().flush();
        this.sampleListeners(recording);
        this.listeners.clearFlash();
        this.layers.consumeFlash(recording.flash());
        recording.writer().endTick();
        Header header = recording.writer().finish(recording.clock().tick(), headerListeners(recording));
        DiscContainer.pack(recording.recordingDir(), header, recording.disc(), recording.config().storage().codec());
        DiscContainer.deleteRecording(recording.recordingDir());
        JukeboxMod.LOGGER.info("Saved recording {} to {}", recording.name(), recording.disc());
        return recording.disc();
    }

    /**
     * Throws the recording away, {@code .recording/} included.
     * @return the name of the discarded recording
     * @throws IllegalStateException if nothing is being recorded
     */
    public String cancel() throws IOException {
        Recording recording = this.take();
        this.listeners.clearFlash();
        this.layers.consumeFlash(recording.flash());
        recording.writer().close();
        DiscContainer.deleteRecording(recording.recordingDir());
        JukeboxMod.LOGGER.info("Cancelled recording {}", recording.name());
        return recording.name();
    }

    /**
     * Writes the merged packet sounds and tick rate changes, then samples the listeners and closes the jukebox
     * tick if game elements ran. While frozen the tick stays open, so everything that happens during a freeze
     * lands on the same tick and the listeners are sampled once, when it closes.
     */
    private void onEndTick() {
        if (this.recording == null) {
            return;
        }
        DiscWriter writer = this.recording.writer();
        TickClock clock = this.recording.clock();
        try {
            this.recording.packetRecorder().flush();
            JukeboxEvent.TimingEvent timing = clock.poll();
            if (timing != null) {
                writer.add(timing);
            }
            if (clock.advance()) {
                this.sampleListeners(this.recording);
                writer.endTick();
                writer.beginTick(clock.tick());
            }
        } catch (IOException | RuntimeException e) {
            JukeboxMod.LOGGER.error("Recording {} failed; its .recording/ is left as it is", this.recording.name(), e);
            this.layers.consumeFlash(this.recording.flash());
            this.recording = null;
            this.listeners.clearFlash();
            try {
                writer.close();
            } catch (IOException closeFailure) {
                e.addSuppressed(closeFailure);
            }
        }
    }

    /** Saves a running recording when the server stops; on failure the {@code .recording/} is left as it is. */
    private void onShutdown() {
        if (this.recording == null) {
            return;
        }
        try {
            this.stop();
        } catch (IOException | RuntimeException e) {
            JukeboxMod.LOGGER.error("Could not save the recording on shutdown", e);
        }
    }

    private void sampleListeners(Recording recording) throws IOException {
        for (JukeboxEvent.ListenerEvent event : recording.listenerSampler().sample(this.listeners.enabledListeners(), uuid -> this.findPlayer(recording, uuid))) {
            recording.writer().add(event);
        }
    }

    private ListenerSampler.@Nullable Pose findPlayer(Recording recording, UUID uuid) {
        ServerPlayer player = this.server.getPlayerList().getPlayer(uuid);
        if (player == null) {
            return null;
        }
        recording.playerNames().put(uuid, player.getGameProfile().name());
        Vec3 eye = player.getEyePosition();
        return new ListenerSampler.Pose(
                player.level().dimension().identifier().toString(),
                eye.x, eye.y, eye.z,
                player.getYRot(),
                player.getXRot(),
                player.getEyeHeight()
        );
    }

    private static List<Header.Listener> headerListeners(Recording recording) {
        List<Header.Listener> listeners = new ArrayList<>();
        for (Map.Entry<String, ListenerDefinition> entry : recording.listenerSampler().recorded().entrySet()) {
            String name = null;
            if (entry.getValue() instanceof ListenerDefinition.Player player) {
                name = recording.playerNames().get(player.uuid());
            }
            listeners.add(new Header.Listener(entry.getKey(), entry.getValue(), name));
        }
        return listeners;
    }

    private Recording take() {
        if (this.recording == null) {
            throw new IllegalStateException("not recording");
        }
        Recording recording = this.recording;
        this.recording = null;
        return recording;
    }

    /** Rejects names that would leave {@link #discDir()} or are not valid file names on this system. */
    private Path resolveInDiscDir(String fileName, String name) {
        Path discDir = this.discDir();
        Path path;
        try {
            path = discDir.resolve(fileName).normalize();
        } catch (InvalidPathException e) {
            throw new IllegalArgumentException("invalid name: " + name, e);
        }
        if (name.isEmpty() || !discDir.equals(path.getParent())) {
            throw new IllegalArgumentException("invalid name: " + name);
        }
        return path;
    }
}
