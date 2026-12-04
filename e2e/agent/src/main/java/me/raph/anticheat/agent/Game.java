package me.raph.anticheat.agent;

import com.mojang.blaze3d.platform.InputConstants;
import me.raph.anticheat.line.Driver;
import me.raph.anticheat.line.Key;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

import java.util.Objects;

/**
 * The game, for the {@link Driver}: keys go through {@link KeyMapping#set} and {@link KeyMapping#click} with the
 * key a mapping is bound to, exactly what the keyboard and mouse handlers do for a physical press. Only valid while
 * the player is in a world.
 */
final class Game implements Driver.Body {

    private final Minecraft minecraft;

    Game(Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    private LocalPlayer player() {
        return Objects.requireNonNull(minecraft.player, "not in a world");
    }

    @Override
    public double x() {
        return player().getX();
    }

    @Override
    public double y() {
        return player().getY();
    }

    @Override
    public double z() {
        return player().getZ();
    }

    @Override
    public boolean onGround() {
        return player().onGround();
    }

    private KeyMapping mapping(Key key) {
        Options options = minecraft.options;
        return switch (key) {
            case FORWARD -> options.keyUp;
            case BACK -> options.keyDown;
            case LEFT -> options.keyLeft;
            case RIGHT -> options.keyRight;
            case JUMP -> options.keyJump;
            case SNEAK -> options.keyShift;
            case SPRINT -> options.keySprint;
            case ATTACK -> options.keyAttack;
            case USE -> options.keyUse;
            case HOTBAR_1, HOTBAR_2, HOTBAR_3, HOTBAR_4, HOTBAR_5, HOTBAR_6, HOTBAR_7, HOTBAR_8, HOTBAR_9 ->
                    options.keyHotbarSlots[key.ordinal() - Key.HOTBAR_1.ordinal()];
        };
    }

    @Override
    public void key(Key key, boolean down, boolean click) {
        InputConstants.Key bound = InputConstants.getKey(mapping(key).saveString());
        KeyMapping.set(bound, down);
        if (click) {
            KeyMapping.click(bound);
        }
    }

    @Override
    public boolean isDown(Key key) {
        return mapping(key).isDown();
    }

    @Override
    public void options(boolean autoJump, boolean toggleSprint) {
        minecraft.options.autoJump().set(autoJump);
        minecraft.options.toggleSprint().set(toggleSprint);
    }

    @Override
    public void canary() {
        LocalPlayer player = player();
        ClientPacketListener connection = minecraft.getConnection();
        if (connection != null) {
            connection.send(new ServerboundMovePlayerPacket.Rot(player.getYRot(), 95f, player.onGround(),
                    player.horizontalCollision));
        }
    }
}
