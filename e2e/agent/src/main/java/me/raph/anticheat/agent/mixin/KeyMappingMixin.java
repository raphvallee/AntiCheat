package me.raph.anticheat.agent.mixin;

import me.raph.anticheat.agent.WatchMode;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@link KeyMapping#setAll} reads the physical keyboard state directly (when the mouse is grabbed again, on some
 * platforms), past the event gate: in watch mode, it does nothing.
 */
@Mixin(KeyMapping.class)
abstract class KeyMappingMixin {

    @Inject(method = "setAll", at = @At("HEAD"), cancellable = true)
    private static void lineAgent$setAll(CallbackInfo ci) {
        if (WatchMode.active()) {
            ci.cancel();
        }
    }
}
