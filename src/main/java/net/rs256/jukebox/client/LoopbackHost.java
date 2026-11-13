package net.rs256.jukebox.client;

import net.minecraft.client.sounds.SoundManager;
import org.jspecify.annotations.Nullable;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.SOFTLoopback;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Runs the client's own sound engine on an OpenAL loopback device instead of the speakers, so its output can
 * be rendered sample by sample. Between {@link #enter} and {@link #exit} the game makes no sound.
 * Switching reloads the sound engine, which stops every playing sound.
 */
public final class LoopbackHost {
    private record Format(int sampleRate, int alcChannels) {
    }

    private static @Nullable Format format;
    private static int channels;
    private static long device;
    private static boolean driving;

    private LoopbackHost() {
    }

    public static boolean isActive() {
        return format != null;
    }

    /** Whether a call into the sound engine now comes from the game instead of {@link #drive}. */
    public static boolean isGameBlocked() {
        return format != null && !driving;
    }

    /** Lets {@code action} through to the sound engine while the game is kept out. */
    public static void drive(Runnable action) {
        driving = true;
        try {
            action.run();
        } finally {
            driving = false;
        }
    }

    /** Asks a temporary device, so an unsupported format never takes the live device down. */
    public static boolean isFormatSupported(int sampleRate, int channels) {
        int alcChannels = alcChannels(channels);
        long temporary = SOFTLoopback.alcLoopbackOpenDeviceSOFT((ByteBuffer) null);
        if (temporary == 0L) {
            return false;
        }
        try {
            return SOFTLoopback.alcIsRenderFormatSupportedSOFT(temporary, sampleRate, alcChannels, SOFTLoopback.ALC_FLOAT_SOFT);
        } finally {
            ALC10.alcCloseDevice(temporary);
        }
    }

    /**
     * @param channels 1 or 2
     * @throws IllegalStateException    if already entered, or the sound engine could not start on the loopback device
     * @throws IllegalArgumentException if the format is not supported
     */
    public static void enter(SoundManager soundManager, int sampleRate, int channels) {
        if (format != null) {
            throw new IllegalStateException("already on the loopback device");
        }
        if (!isFormatSupported(sampleRate, channels)) {
            throw new IllegalArgumentException("unsupported format: " + sampleRate + " Hz, " + channels + " channels");
        }
        format = new Format(sampleRate, alcChannels(channels));
        LoopbackHost.channels = channels;
        drive(soundManager::reload);

        if (!isCurrentContextOnDevice()) {
            format = null;
            device = 0L;
            soundManager.reload();
            throw new IllegalStateException("the sound engine did not start on the loopback device");
        }
    }

    /** @throws IllegalStateException if not entered */
    public static void exit(SoundManager soundManager) {
        if (format == null) {
            throw new IllegalStateException("not on the loopback device");
        }
        format = null;
        device = 0L;
        soundManager.reload();
    }

    /**
     * Renders {@code frames} sample frames into {@code samples} from its position, which does not move.
     * @throws IllegalArgumentException if {@code samples} is not direct or has no room for them
     * @throws IllegalStateException    if not entered
     */
    public static void render(FloatBuffer samples, int frames) {
        if (format == null) {
            throw new IllegalStateException("not on the loopback device");
        }
        if (!samples.isDirect() || samples.remaining() < frames * channels) {
            throw new IllegalArgumentException("need a direct buffer with room for " + frames + " frames");
        }
        SOFTLoopback.alcRenderSamplesSOFT(device, samples, frames);
    }

    /** Replaces the device {@code Library#init} opens. */
    public static long openDevice() {
        device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((ByteBuffer) null);
        if (device == 0L) {
            throw new IllegalStateException("Failed to open the OpenAL loopback device");
        }
        return device;
    }

    /** {@code attributes}, zero-terminated, with the render format added: a loopback context needs it. */
    public static IntBuffer contextAttributes(MemoryStack stack, IntBuffer attributes) {
        if (format == null) {
            throw new IllegalStateException("not on the loopback device");
        }
        IntBuffer source = attributes.duplicate();
        IntBuffer merged = stack.callocInt(source.remaining() + 6);
        while (source.remaining() >= 2 && source.get(source.position()) != 0) {
            merged.put(source.get()).put(source.get());
        }
        merged.put(SOFTLoopback.ALC_FORMAT_TYPE_SOFT).put(SOFTLoopback.ALC_FLOAT_SOFT);
        merged.put(SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT).put(format.alcChannels());
        merged.put(ALC10.ALC_FREQUENCY).put(format.sampleRate());
        return merged.put(0).flip();
    }

    private static boolean isCurrentContextOnDevice() {
        long context = ALC10.alcGetCurrentContext();
        return device != 0L && context != 0L && ALC10.alcGetContextsDevice(context) == device;
    }

    private static int alcChannels(int channels) {
        if (channels == 1) {
            return SOFTLoopback.ALC_MONO_SOFT;
        } else if (channels == 2) {
            return SOFTLoopback.ALC_STEREO_SOFT;
        } else {
            throw new IllegalArgumentException("channels must be 1 or 2: " + channels);
        }
    }
}
