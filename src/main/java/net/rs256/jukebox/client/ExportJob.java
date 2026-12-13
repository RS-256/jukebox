package net.rs256.jukebox.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.rs256.jukebox.JukeboxMod;
import net.rs256.jukebox.command.Messages;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Runs one export a few ticks at a time on the client thread, so the game keeps drawing. The game makes no sound
 * until it ends. Progress goes to the action bar, the result to the chat.
 */
public final class ExportJob {
    /** Client thread time spent rendering per client tick. */
    private static final long BUDGET_NANOS = 20_000_000L;
    private static final long PROGRESS_INTERVAL_NANOS = 500_000_000L;

    private static @Nullable ExportJob running;

    private final RenderScheduler scheduler;
    private final Path wav;
    /** run once when it ends, however it ends */
    private final Runnable onEnd;
    private final long started = System.nanoTime();
    private long lastProgress;

    private ExportJob(RenderScheduler scheduler, Path wav, Runnable onEnd) {
        this.scheduler = scheduler;
        this.wav = wav;
        this.onEnd = onEnd;
    }

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(minecraft -> {
            if (running != null) {
                running.tick(minecraft);
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(minecraft -> {
            if (running != null) {
                running.fail(new IOException("the game is closing"));
            }
        });
    }

    public static boolean isRunning() {
        return running != null;
    }

    /**
     * @param onEnd run once when the export ends, whether written, failed or stopped by closing the game
     * @throws IllegalStateException if an export is running
     */
    public static void start(RenderScheduler scheduler, Path wav, Runnable onEnd) {
        if (running != null) {
            throw new IllegalStateException("already exporting " + running.wav.getFileName());
        }
        running = new ExportJob(scheduler, wav, onEnd);
    }

    private void tick(Minecraft minecraft) {
        long deadline = System.nanoTime() + BUDGET_NANOS;
        try {
            while (System.nanoTime() < deadline) {
                if (!this.scheduler.step()) {
                    this.finish(minecraft);
                    return;
                }
            }
        } catch (IOException | RuntimeException e) {
            this.fail(e);
            return;
        }
        long now = System.nanoTime();
        if (now - this.lastProgress >= PROGRESS_INTERVAL_NANOS) {
            this.lastProgress = now;
            int percent = (int) Math.min(100L, 100L * this.scheduler.tick() / Math.max(1, this.scheduler.durationTicks() + 1));
            minecraft.gui.setOverlayMessage(Messages.translatable("jukebox.export.progress", this.wav.getFileName().toString(), percent), false);
        }
    }

    private void finish(Minecraft minecraft) {
        running = null;
        this.onEnd.run();
        try {
            this.scheduler.close();
        } catch (IOException | RuntimeException e) {
            this.delete();
            report(Messages.translatable("jukebox.export.failed", this.wav.getFileName().toString(), String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED));
            JukeboxMod.LOGGER.error("Could not finish {}", this.wav, e);
            return;
        }
        long millis = (System.nanoTime() - this.started) / 1_000_000L;
        JukeboxMod.LOGGER.info("Exported {} in {} ms", this.wav, millis);
        minecraft.gui.setOverlayMessage(Messages.translatable("jukebox.export.progress", this.wav.getFileName().toString(), 100), false);
        report(Messages.translatable("jukebox.export.done", this.wav.getFileName().toString(), millis / 1000.0));
    }

    /** Throws the half-written wav away; the sound engine goes back to the speakers. */
    private void fail(Exception e) {
        running = null;
        this.onEnd.run();
        try {
            this.scheduler.close();
        } catch (IOException | RuntimeException closeFailure) {
            e.addSuppressed(closeFailure);
        }
        this.delete();
        JukeboxMod.LOGGER.error("Export to {} failed", this.wav, e);
        report(Messages.translatable("jukebox.export.failed", this.wav.getFileName().toString(), String.valueOf(e.getMessage())).withStyle(ChatFormatting.RED));
    }

    private void delete() {
        try {
            Files.deleteIfExists(this.wav);
        } catch (IOException e) {
            JukeboxMod.LOGGER.warn("Could not delete {}", this.wav, e);
        }
    }

    private static void report(Component message) {
        Minecraft.getInstance().gui.getChat().addMessage(message);
    }
}
