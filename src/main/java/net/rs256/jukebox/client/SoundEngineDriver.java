package net.rs256.jukebox.client;

import com.mojang.blaze3d.audio.ListenerTransform;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.rs256.jukebox.JukeboxMod;
import org.jspecify.annotations.Nullable;

import java.nio.FloatBuffer;
import java.util.concurrent.CompletionException;

/**
 * Drives the sound engine by hand while {@link LoopbackHost} is entered, so the same calls always give the same
 * samples. Runs on the client thread like the vanilla callers. Everything that touches OpenAL is queued in order
 * on the sound engine's executor, and {@link #render} waits for that queue.
 */
public final class SoundEngineDriver {
    private final SoundManager soundManager;
    private final SoundEngine soundEngine;

    public SoundEngineDriver(SoundManager soundManager) {
        this.soundManager = soundManager;
        this.soundEngine = soundManager.soundEngine;
    }

    /**
     * Loads the buffers these sounds will use, so that attaching them later happens right in {@link #play}
     * instead of on an IO thread. Resolving uses up the sound's random, so pass other instances than the played ones.
     */
    public void preload(Iterable<? extends SoundInstance> sounds) {
        for (SoundInstance instance : sounds) {
            if (instance.resolve(this.soundManager) == null) {
                continue;
            }
            Sound sound = instance.getSound();
            if (sound == SoundManager.EMPTY_SOUND || sound == SoundManager.INTENTIONALLY_EMPTY_SOUND || sound.shouldStream()) {
                continue;
            }
            try {
                this.soundEngine.soundBuffers.getCompleteBuffer(sound.getPath()).join();
            } catch (CompletionException e) {
                JukeboxMod.LOGGER.warn("Could not load sound {}", sound.getPath(), e);
            }
        }
    }

    public void play(SoundInstance sound) {
        LoopbackHost.drive(() -> this.soundEngine.play(sound));
    }

    /** Both null stops everything. */
    public void stop(@Nullable Identifier sound, @Nullable SoundSource source) {
        // stopping everything drops the queued tasks, and how many ran by then is up to the executor thread
        this.soundEngine.executor.executeBlocking(() -> {
        });
        LoopbackHost.drive(() -> this.soundEngine.stop(sound, source));
    }

    public void setListener(ListenerTransform transform) {
        this.soundEngine.executor.execute(() -> this.soundEngine.listener.setTransform(transform));
    }

    public void tick() {
        LoopbackHost.drive(() -> this.soundEngine.tick(false));
    }

    /** Whether a sound still plays, as of the last {@link #render}. */
    public boolean isPlaying() {
        return this.soundEngine.executor.submit(() -> this.soundEngine.channelAccess.channels.stream()
                .anyMatch(handle -> handle.channel != null && handle.channel.playing())).join();
    }

    /** Renders after everything called so far. See {@link LoopbackHost#render}. */
    public void render(FloatBuffer samples, int frames) {
        this.soundEngine.executor.executeBlocking(() -> LoopbackHost.render(samples, frames));
    }
}
