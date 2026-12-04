package me.raph.anticheat.agent.mixin;

import com.mojang.blaze3d.platform.SDLEventHandler;
import me.raph.anticheat.agent.WatchMode;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_KeyboardEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Watch mode's gate: every physical input event SDL delivers goes through one of these handlers before the game
 * schedules it. While watch mode is on, they are dropped here, on the render thread.
 */
@Mixin(SDLEventHandler.class)
abstract class SDLEventHandlerMixin {

    /**
     * SDL_EVENT_KEY_UP.
     */
    private static final int KEY_UP = 769;

    @Inject(method = "handleKeyEvent", at = @At("HEAD"), cancellable = true)
    private void lineAgent$key(SDL_Event event, CallbackInfo ci) {
        SDL_KeyboardEvent key = event.key();
        boolean down = event.type() != KEY_UP && !key.repeat();
        if (!WatchMode.active() && !down) {
            return;
        }
        boolean pass;
        if (down) {
            // Watched in and out of watch mode: the same sequence turns it on and off.
            pass = WatchMode.keyDown(key.scancode(), key.key());
        } else if (event.type() == KEY_UP) {
            pass = WatchMode.isFullscreenKey(key.scancode());
        } else {
            pass = WatchMode.isFullscreenKey(key.scancode());
            if (!pass) {
                WatchMode.touched();
            }
        }
        if (!pass) {
            ci.cancel();
        }
    }

    @Inject(method = {"handleMouseMotionEvent", "handleMouseButtonEvent", "handleMouseWheelEvent"},
            at = @At("HEAD"), cancellable = true)
    private void lineAgent$mouse(SDL_Event event, CallbackInfo ci) {
        if (WatchMode.active()) {
            WatchMode.touched();
            ci.cancel();
        }
    }

    @Inject(method = {"handleTextInputEvent", "handleTextEditingEvent", "handleDropCompleteEvent"},
            at = @At("HEAD"), cancellable = true)
    private void lineAgent$other(SDL_Event event, CallbackInfo ci) {
        if (WatchMode.active()) {
            ci.cancel();
        }
    }
}
