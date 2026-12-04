package me.raph.anticheat.agent;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Arrays;

/**
 * Watch mode: the agent's window ignores the physical keyboard and mouse, so it can be watched full screen without
 * touching the run. Every key, mouse button, wheel, motion, text and file drop event is dropped before the game sees
 * it (see {@code SDLEventHandlerMixin}), except the fullscreen key. Any such input while the window is focused shows
 * a notice that fades in, then fades out 3 seconds after the last input.
 *
 * <p>On by default; {@code -Dline.watch=false} starts without it. Typing space, space, {@code control}, space, space
 * toggles it, and is the only way out. All state is touched on the render thread only.
 */
public final class WatchMode {

    private static final Logger LOGGER = LoggerFactory.getLogger("LineAgent");
    private static final String NOTICE = "Game currently in watch mode";
    private static final long FADE_IN_MILLIS = 250L;
    private static final long HOLD_MILLIS = 3_000L;
    private static final long FADE_OUT_MILLIS = 500L;
    /**
     * SDL keycodes (layout aware: letters are their lowercase character) of the sequence that toggles watch mode.
     */
    private static final int[] TOGGLE ="  control  ".chars().toArray();

    private static boolean active = Boolean.parseBoolean(System.getProperty("line.watch", "true"));
    private static final int[] typed = new int[TOGGLE.length];
    private static long shownAt;
    private static long lastInput = Long.MIN_VALUE / 2;

    private WatchMode() {
    }

    static void register() {
        if (active) {
            LOGGER.info("Watch mode on: keyboard and mouse ignored until space space control space space");
        }
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("anticheat-line-agent", "watch_mode"),
                WatchMode::render);
    }

    public static boolean active() {
        return active;
    }

    /**
     * A key went down (not a repeat), in or out of watch mode. Returns whether the game may still see it: in watch
     * mode, only the fullscreen key, so the window can go full screen while watching.
     */
    public static boolean keyDown(int scancode, int keycode) {
        System.arraycopy(typed, 1, typed, 0, typed.length - 1);
        typed[typed.length - 1] = keycode;
        if (Arrays.equals(typed, TOGGLE)) {
            toggle();
            // The last space of the sequence is not a jump.
            return false;
        }
        if (!active || isFullscreenKey(scancode)) {
            return true;
        }
        touched();
        return false;
    }

    private static void toggle() {
        active = !active;
        Arrays.fill(typed, 0);
        lastInput = Long.MIN_VALUE / 2;
        if (active) {
            // Typing the sequence in game opens the chat (t) and fills it: close it, or the agent stays paused
            // behind a screen nobody can close.
            Minecraft.getInstance().gui.setScreen(null);
            LOGGER.info("Watch mode on: keyboard and mouse ignored until space space control space space");
        } else {
            LOGGER.info("Watch mode off: keyboard and mouse control the game");
        }
    }

    /**
     * Whether a key event (down, up or repeat) is the fullscreen key, which watch mode lets through.
     */
    public static boolean isFullscreenKey(int scancode) {
        Minecraft minecraft = Minecraft.getInstance();
        return InputConstants.getKey(minecraft.options.keyFullscreen.saveString()).getValue() == scancode;
    }

    /**
     * Some physical input reached the window: show the notice if the window is focused.
     */
    public static void touched() {
        if (!Minecraft.getInstance().isWindowActive()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (alpha(now) == 0f) {
            shownAt = now;
        }
        lastInput = now;
    }

    private static float alpha(long now) {
        long sinceInput = now - lastInput;
        if (sinceInput >= HOLD_MILLIS + FADE_OUT_MILLIS) {
            return 0f;
        }
        float in = Math.min(1f, (now - shownAt) / (float) FADE_IN_MILLIS);
        float out = sinceInput <= HOLD_MILLIS ? 1f : 1f - (sinceInput - HOLD_MILLIS) / (float) FADE_OUT_MILLIS;
        return Math.max(0f, Math.min(in, out));
    }

    private static void render(GuiGraphicsExtractor graphics, DeltaTracker delta) {
        float alpha = alpha(System.currentTimeMillis());
        if (!active || alpha <= 0.02f) {
            return;
        }
        Font font = Minecraft.getInstance().font;
        int width = font.width(NOTICE);
        int x = graphics.guiWidth() / 2;
        int y = graphics.guiHeight() / 3;
        graphics.fill(x - width / 2 - 8, y - 6, x + width / 2 + 8, y + font.lineHeight + 4,
                ARGB.color(Math.round(alpha * 160), 0x000000));
        graphics.centeredText(font, NOTICE, x, y, ARGB.color(Math.round(alpha * 255), 0xFFFFFF));
    }
}
