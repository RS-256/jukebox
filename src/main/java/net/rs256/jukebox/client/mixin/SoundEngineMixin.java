package net.rs256.jukebox.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Options;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.rs256.jukebox.client.LoopbackHost;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Keeps the game away from the sound engine while {@link LoopbackHost} is entered. */
@Mixin(SoundEngine.class)
public abstract class SoundEngineMixin {
    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void jukebox$blockGamePlay(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        if (LoopbackHost.isGameBlocked()) {
            cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
        }
    }

    @Inject(
            method = {
                    "reload",
                    "tick",
                    "stopAll",
                    "stop(Lnet/minecraft/resources/Identifier;Lnet/minecraft/sounds/SoundSource;)V",
                    "playDelayed",
                    "queueTickingSound",
                    "updateSource",
                    "pauseAllExcept",
                    "resume",
                    "updateCategoryVolume",
                    "refreshCategoryVolume"
            },
            at = @At("HEAD"),
            cancellable = true
    )
    private void jukebox$blockGameCall(CallbackInfo ci) {
        if (LoopbackHost.isGameBlocked()) {
            ci.cancel();
        }
    }

    /** A new default device would reload the engine in the middle of a render. */
    @Inject(method = "shouldChangeDevice", at = @At("HEAD"), cancellable = true)
    private void jukebox$keepDevice(CallbackInfoReturnable<Boolean> cir) {
        if (LoopbackHost.isActive()) {
            cir.setReturnValue(false);
        }
    }

    /** The volumes the export started with, see {@link LoopbackHost#finalVolume}. */
    @WrapOperation(method = "calculateVolume(FLnet/minecraft/sounds/SoundSource;)F", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Options;getFinalSoundSourceVolume(Lnet/minecraft/sounds/SoundSource;)F"))
    private float jukebox$exportVolume(Options options, SoundSource source, Operation<Float> original) {
        if (LoopbackHost.isActive()) {
            return LoopbackHost.finalVolume(source);
        }
        return original.call(options, source);
    }

    /** Opened on an IO thread otherwise, so the stream would start at a varying point. */
    @WrapOperation(method = "play", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/sounds/SoundBufferLibrary;getStream(Lnet/minecraft/resources/Identifier;Z)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<AudioStream> jukebox$waitForStream(SoundBufferLibrary buffers, Identifier path, boolean looping, Operation<CompletableFuture<AudioStream>> original) {
        CompletableFuture<AudioStream> stream = original.call(buffers, path, looping);
        if (LoopbackHost.isActive()) {
            try {
                stream.join();
            } catch (CompletionException e) {
                // nothing to play, same as without waiting
            }
        }
        return stream;
    }
}
