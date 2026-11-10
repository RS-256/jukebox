package net.rs256.jukebox.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.audio.Library;
import net.rs256.jukebox.client.LoopbackHost;
import org.lwjgl.system.MemoryStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.nio.IntBuffer;

@Mixin(Library.class)
public abstract class LibraryMixin {
    @WrapOperation(method = "init", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/audio/Library;openDeviceOrFallback(Ljava/lang/String;)J"))
    private long jukebox$openLoopbackDevice(String name, Operation<Long> original) {
        if (LoopbackHost.isActive()) {
            return LoopbackHost.openDevice();
        }
        return original.call(name);
    }

    @WrapOperation(method = "init", at = @At(value = "INVOKE", remap = false, target = "Lorg/lwjgl/openal/ALC10;alcCreateContext(JLjava/nio/IntBuffer;)J"))
    private long jukebox$addLoopbackFormat(long device, IntBuffer attributes, Operation<Long> original) {
        if (!LoopbackHost.isActive()) {
            return original.call(device, attributes);
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return original.call(device, LoopbackHost.contextAttributes(stack, attributes));
        }
    }
}
