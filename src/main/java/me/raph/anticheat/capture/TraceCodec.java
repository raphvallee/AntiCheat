package me.raph.anticheat.capture;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.potion.PotionType;
import com.github.retrooper.packetevents.protocol.potion.PotionTypes;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.IntegrationInput;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.update.BlockPos;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.MotionType;
import me.raph.anticheat.update.PredictionUpdate;
import me.raph.anticheat.update.Vec3;
import org.bukkit.GameMode;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.MainHand;
import org.jspecify.annotations.Nullable;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static me.raph.anticheat.capture.TraceFormat.*;

/**
 * Payloads of trace entries: every {@link PacketInput}, answer, event and outcome, in a compact binary form.
 *
 * <p>Writing runs on the main thread, as the dispatcher processes each input, so the values are exactly the ones
 * the checks saw (chunk sections in particular are changed later by block updates). Reading PacketEvents types back
 * (entity, potion and item types, chunk sections) needs a PacketEvents instance: the plugin's own on a server, the
 * offline one of the replay tools otherwise.
 *
 * <p>Ids are written in traces: add new records at the end with new ids, never renumber. Enums are written by name.
 */
public final class TraceCodec {

    private static final int SECTION_BLOCKS = 4096;

    private TraceCodec() {
    }

    // ---------------------------------------------------------------- inputs

    public static void writeInput(DataOutput out, PacketInput input) throws IOException {
        switch (input) {
            case ClientPacket packet -> writeClient(out, packet);
            case ServerPacket packet -> writeServer(out, packet);
            case IntegrationInput.Prediction prediction -> {
                writeVarInt(out, 120);
                writePrediction(out, prediction.update());
            }
        }
    }

    public static PacketInput readInput(DataInput in) throws IOException {
        int id = readVarInt(in);
        if (id < 64) {
            return readClient(in, id);
        }
        if (id < 120) {
            return readServer(in, id);
        }
        if (id == 120) {
            return new IntegrationInput.Prediction(readPrediction(in));
        }
        throw new IOException("Unknown input id " + id);
    }

    private static void writeClient(DataOutput out, ClientPacket packet) throws IOException {
        switch (packet) {
            case ClientPacket.Flying p -> {
                writeVarInt(out, 1);
                out.writeDouble(p.x());
                out.writeDouble(p.y());
                out.writeDouble(p.z());
                out.writeFloat(p.yaw());
                out.writeFloat(p.pitch());
                out.writeByte(bits(p.hasPosition(), p.hasRotation(), p.onGround(), p.horizontalCollision()));
            }
            case ClientPacket.TickEnd ignored -> writeVarInt(out, 2);
            case ClientPacket.Input p -> {
                writeVarInt(out, 3);
                out.writeByte(bits(p.forward(), p.backward(), p.left(), p.right(), p.jump(), p.shift(), p.sprint()));
            }
            case ClientPacket.EntityAction p -> {
                writeVarInt(out, 4);
                out.writeInt(p.entityId());
                writeEnum(out, p.action());
                out.writeInt(p.jumpBoost());
            }
            case ClientPacket.TeleportConfirm p -> {
                writeVarInt(out, 5);
                out.writeInt(p.teleportId());
                writeNullableVec(out, p.position());
            }
            case ClientPacket.VehicleMove p -> {
                writeVarInt(out, 6);
                writeVec(out, p.position());
                out.writeFloat(p.yaw());
                out.writeFloat(p.pitch());
                out.writeBoolean(p.onGround());
            }
            case ClientPacket.SteerBoat p -> {
                writeVarInt(out, 7);
                out.writeByte(bits(p.leftPaddle(), p.rightPaddle()));
            }
            case ClientPacket.Abilities p -> {
                writeVarInt(out, 8);
                out.writeBoolean(p.flying());
            }
            case ClientPacket.PlayerLoaded ignored -> writeVarInt(out, 9);
            case ClientPacket.Attack p -> {
                writeVarInt(out, 10);
                out.writeInt(p.entityId());
            }
            case ClientPacket.Interact p -> {
                writeVarInt(out, 11);
                out.writeInt(p.entityId());
                writeEnum(out, p.type());
                writeEnum(out, p.hand());
                writeNullableVec(out, p.target());
                out.writeBoolean(p.sneaking());
            }
            case ClientPacket.Swing p -> {
                writeVarInt(out, 12);
                writeEnum(out, p.hand());
            }
            case ClientPacket.Dig p -> {
                writeVarInt(out, 13);
                writeEnum(out, p.action());
                writeBlockPos(out, p.position());
                writeNullableEnum(out, p.face());
                out.writeInt(p.faceId());
                out.writeInt(p.sequence());
            }
            case ClientPacket.PlaceBlock p -> {
                writeVarInt(out, 14);
                writeEnum(out, p.hand());
                writeBlockPos(out, p.position());
                writeNullableEnum(out, p.face());
                out.writeInt(p.faceId());
                out.writeFloat(p.cursorX());
                out.writeFloat(p.cursorY());
                out.writeFloat(p.cursorZ());
                out.writeByte(bits(p.insideBlock(), p.worldBorderHit()));
                out.writeInt(p.sequence());
            }
            case ClientPacket.UseItem p -> {
                writeVarInt(out, 15);
                writeEnum(out, p.hand());
                out.writeInt(p.sequence());
                out.writeFloat(p.yaw());
                out.writeFloat(p.pitch());
            }
            case ClientPacket.PickBlock p -> {
                writeVarInt(out, 16);
                writeBlockPos(out, p.position());
                out.writeBoolean(p.includeData());
            }
            case ClientPacket.PickEntity p -> {
                writeVarInt(out, 17);
                out.writeInt(p.entityId());
                out.writeBoolean(p.includeData());
            }
            case ClientPacket.Spectate p -> {
                writeVarInt(out, 18);
                writeUuid(out, p.target());
            }
            case ClientPacket.HeldSlot p -> {
                writeVarInt(out, 19);
                out.writeInt(p.slot());
            }
            case ClientPacket.ClickWindow p -> {
                writeVarInt(out, 20);
                out.writeInt(p.windowId());
                out.writeInt(p.stateId());
                out.writeInt(p.slot());
                out.writeInt(p.button());
                writeEnum(out, p.type());
                out.writeInt(p.changedSlots());
            }
            case ClientPacket.CloseWindow p -> {
                writeVarInt(out, 21);
                out.writeInt(p.windowId());
            }
            case ClientPacket.CreativeSlot p -> {
                writeVarInt(out, 22);
                out.writeInt(p.slot());
            }
            case ClientPacket.SelectBundleItem p -> {
                writeVarInt(out, 23);
                out.writeInt(p.slot());
                out.writeInt(p.selectedIndex());
            }
            case ClientPacket.EditBook p -> {
                writeVarInt(out, 24);
                out.writeInt(p.slot());
                out.writeInt(p.pages());
                out.writeInt(p.longestPage());
                writeNullableString(out, p.title());
            }
            case ClientPacket.NameItem p -> {
                writeVarInt(out, 25);
                writeString(out, p.name());
            }
            case ClientPacket.Pong p -> {
                writeVarInt(out, 26);
                out.writeInt(p.id());
            }
            case ClientPacket.KeepAlive p -> {
                writeVarInt(out, 27);
                out.writeLong(p.id());
            }
            case ClientPacket.Chat p -> {
                writeVarInt(out, 28);
                writeString(out, p.message());
            }
            case ClientPacket.Command p -> {
                writeVarInt(out, 29);
                writeString(out, p.command());
            }
            case ClientPacket.TabComplete p -> {
                writeVarInt(out, 30);
                out.writeInt(p.transactionId());
                writeString(out, p.text());
            }
            case ClientPacket.PluginMessage p -> {
                writeVarInt(out, 31);
                writeString(out, p.channel());
                out.writeInt(p.length());
            }
            case ClientPacket.Settings p -> {
                writeVarInt(out, 32);
                writeString(out, p.locale());
                out.writeInt(p.viewDistance());
                writeEnum(out, p.chatMode());
                out.writeBoolean(p.chatColors());
                writeEnum(out, p.mainHand());
            }
            case ClientPacket.ClientStatus p -> {
                writeVarInt(out, 33);
                writeEnum(out, p.action());
            }
            case ClientPacket.ChunkBatchAck p -> {
                writeVarInt(out, 34);
                out.writeFloat(p.desiredChunksPerTick());
            }
            case ClientPacket.ResourcePackStatus p -> {
                writeVarInt(out, 35);
                writeUuid(out, p.packId());
                writeString(out, p.result());
            }
            case ClientPacket.Other p -> {
                writeVarInt(out, 36);
                writeString(out, p.type());
            }
        }
    }

    private static ClientPacket readClient(DataInput in, int id) throws IOException {
        return switch (id) {
            case 1 -> {
                double x = in.readDouble();
                double y = in.readDouble();
                double z = in.readDouble();
                float yaw = in.readFloat();
                float pitch = in.readFloat();
                int b = in.readByte();
                yield new ClientPacket.Flying(x, y, z, yaw, pitch, bit(b, 0), bit(b, 1), bit(b, 2), bit(b, 3));
            }
            case 2 -> new ClientPacket.TickEnd();
            case 3 -> {
                int b = in.readByte();
                yield new ClientPacket.Input(bit(b, 0), bit(b, 1), bit(b, 2), bit(b, 3), bit(b, 4), bit(b, 5),
                        bit(b, 6));
            }
            case 4 -> new ClientPacket.EntityAction(in.readInt(),
                    readEnum(in, ClientPacket.EntityActionType.class, ClientPacket.EntityActionType.UNKNOWN),
                    in.readInt());
            case 5 -> new ClientPacket.TeleportConfirm(in.readInt(), readNullableVec(in));
            case 6 -> new ClientPacket.VehicleMove(readVec(in), in.readFloat(), in.readFloat(), in.readBoolean());
            case 7 -> {
                int b = in.readByte();
                yield new ClientPacket.SteerBoat(bit(b, 0), bit(b, 1));
            }
            case 8 -> new ClientPacket.Abilities(in.readBoolean());
            case 9 -> new ClientPacket.PlayerLoaded();
            case 10 -> new ClientPacket.Attack(in.readInt());
            case 11 -> new ClientPacket.Interact(in.readInt(),
                    readEnum(in, ClientPacket.InteractType.class, ClientPacket.InteractType.INTERACT),
                    readEnum(in, EquipmentSlot.class, EquipmentSlot.HAND), readNullableVec(in), in.readBoolean());
            case 12 -> new ClientPacket.Swing(readEnum(in, EquipmentSlot.class, EquipmentSlot.HAND));
            case 13 -> new ClientPacket.Dig(readEnum(in, ClientPacket.DigAction.class, ClientPacket.DigAction.UNKNOWN),
                    readBlockPos(in), readNullableEnum(in, BlockFace.class), in.readInt(), in.readInt());
            case 14 -> {
                EquipmentSlot hand = readEnum(in, EquipmentSlot.class, EquipmentSlot.HAND);
                BlockPos position = readBlockPos(in);
                BlockFace face = readNullableEnum(in, BlockFace.class);
                int faceId = in.readInt();
                float cx = in.readFloat();
                float cy = in.readFloat();
                float cz = in.readFloat();
                int b = in.readByte();
                yield new ClientPacket.PlaceBlock(hand, position, face, faceId, cx, cy, cz, bit(b, 0), bit(b, 1),
                        in.readInt());
            }
            case 15 -> new ClientPacket.UseItem(readEnum(in, EquipmentSlot.class, EquipmentSlot.HAND), in.readInt(),
                    in.readFloat(), in.readFloat());
            case 16 -> new ClientPacket.PickBlock(readBlockPos(in), in.readBoolean());
            case 17 -> new ClientPacket.PickEntity(in.readInt(), in.readBoolean());
            case 18 -> new ClientPacket.Spectate(readUuid(in));
            case 19 -> new ClientPacket.HeldSlot(in.readInt());
            case 20 -> new ClientPacket.ClickWindow(in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                    readEnum(in, ClientPacket.ClickType.class, ClientPacket.ClickType.UNKNOWN), in.readInt());
            case 21 -> new ClientPacket.CloseWindow(in.readInt());
            case 22 -> new ClientPacket.CreativeSlot(in.readInt());
            case 23 -> new ClientPacket.SelectBundleItem(in.readInt(), in.readInt());
            case 24 -> new ClientPacket.EditBook(in.readInt(), in.readInt(), in.readInt(), readNullableString(in));
            case 25 -> new ClientPacket.NameItem(readString(in));
            case 26 -> new ClientPacket.Pong(in.readInt());
            case 27 -> new ClientPacket.KeepAlive(in.readLong());
            case 28 -> new ClientPacket.Chat(readString(in));
            case 29 -> new ClientPacket.Command(readString(in));
            case 30 -> new ClientPacket.TabComplete(in.readInt(), readString(in));
            case 31 -> new ClientPacket.PluginMessage(readString(in), in.readInt());
            case 32 -> new ClientPacket.Settings(readString(in), in.readInt(),
                    readEnum(in, ClientPacket.ChatMode.class, ClientPacket.ChatMode.FULL), in.readBoolean(),
                    readEnum(in, MainHand.class, MainHand.RIGHT));
            case 33 -> new ClientPacket.ClientStatus(
                    readEnum(in, ClientPacket.StatusAction.class, ClientPacket.StatusAction.OTHER));
            case 34 -> new ClientPacket.ChunkBatchAck(in.readFloat());
            case 35 -> new ClientPacket.ResourcePackStatus(readUuid(in), readString(in));
            case 36 -> new ClientPacket.Other(readString(in));
            default -> throw new IOException("Unknown client packet id " + id);
        };
    }

    private static void writeServer(DataOutput out, ServerPacket packet) throws IOException {
        switch (packet) {
            case ServerPacket.Transaction p -> {
                writeVarInt(out, 64);
                out.writeInt(p.id());
            }
            case ServerPacket.KeepAlive p -> {
                writeVarInt(out, 65);
                out.writeLong(p.id());
            }
            case ServerPacket.JoinGame p -> {
                writeVarInt(out, 66);
                out.writeInt(p.entityId());
                writeEnum(out, p.gameMode());
                out.writeInt(p.minY());
                out.writeInt(p.height());
                out.writeInt(p.viewDistance());
            }
            case ServerPacket.Respawn p -> {
                writeVarInt(out, 67);
                writeEnum(out, p.gameMode());
                out.writeInt(p.minY());
                out.writeInt(p.height());
            }
            case ServerPacket.Teleport p -> {
                writeVarInt(out, 68);
                out.writeInt(p.teleportId());
                writeVec(out, p.position());
                out.writeFloat(p.yaw());
                out.writeFloat(p.pitch());
                out.writeInt(p.relativeMask());
            }
            case ServerPacket.Rotation p -> {
                writeVarInt(out, 69);
                out.writeFloat(p.yaw());
                out.writeBoolean(p.relativeYaw());
                out.writeFloat(p.pitch());
                out.writeBoolean(p.relativePitch());
            }
            case ServerPacket.Abilities p -> {
                writeVarInt(out, 70);
                out.writeByte(bits(p.invulnerable(), p.flying(), p.mayFly(), p.instantBuild()));
                out.writeFloat(p.flySpeed());
                out.writeFloat(p.walkSpeed());
            }
            case ServerPacket.GameEvent p -> {
                writeVarInt(out, 71);
                writeString(out, p.reason());
                out.writeFloat(p.value());
            }
            case ServerPacket.Health p -> {
                writeVarInt(out, 72);
                out.writeFloat(p.health());
                out.writeInt(p.food());
                out.writeFloat(p.saturation());
            }
            case ServerPacket.Velocity p -> {
                writeVarInt(out, 73);
                out.writeInt(p.entityId());
                writeVec(out, p.velocity());
            }
            case ServerPacket.Explosion p -> {
                writeVarInt(out, 74);
                writeVec(out, p.center());
                writeNullableVec(out, p.knockback());
            }
            case ServerPacket.SetCooldown p -> {
                writeVarInt(out, 75);
                writeString(out, p.group());
                out.writeInt(p.ticks());
            }
            case ServerPacket.HeldSlot p -> {
                writeVarInt(out, 76);
                out.writeInt(p.slot());
            }
            case ServerPacket.Camera p -> {
                writeVarInt(out, 77);
                out.writeInt(p.entityId());
            }
            case ServerPacket.VehicleMove p -> {
                writeVarInt(out, 78);
                writeVec(out, p.position());
                out.writeFloat(p.yaw());
                out.writeFloat(p.pitch());
            }
            case ServerPacket.WorldBorderCenter p -> {
                writeVarInt(out, 79);
                out.writeDouble(p.x());
                out.writeDouble(p.z());
            }
            case ServerPacket.WorldBorderSize p -> {
                writeVarInt(out, 80);
                out.writeDouble(p.diameter());
            }
            case ServerPacket.ViewDistance p -> {
                writeVarInt(out, 81);
                out.writeInt(p.chunks());
            }
            case ServerPacket.SpawnEntity p -> {
                writeVarInt(out, 82);
                out.writeInt(p.entityId());
                out.writeBoolean(p.uuid() != null);
                if (p.uuid() != null) {
                    writeUuid(out, p.uuid());
                }
                writeString(out, p.type().getName().toString());
                writeVec(out, p.position());
            }
            case ServerPacket.RemoveEntities p -> {
                writeVarInt(out, 83);
                writeInts(out, p.entityIds());
            }
            case ServerPacket.EntityMove p -> {
                writeVarInt(out, 84);
                out.writeInt(p.entityId());
                out.writeDouble(p.dx());
                out.writeDouble(p.dy());
                out.writeDouble(p.dz());
                out.writeBoolean(p.onGround());
            }
            case ServerPacket.EntityPosition p -> {
                writeVarInt(out, 85);
                out.writeInt(p.entityId());
                writeVec(out, p.position());
                out.writeBoolean(p.onGround());
                out.writeInt(p.relativeMask());
            }
            case ServerPacket.Metadata p -> {
                writeVarInt(out, 86);
                out.writeInt(p.entityId());
                out.writeBoolean(p.flags() != null);
                if (p.flags() != null) {
                    out.writeByte(p.flags());
                }
                writeNullableString(out, p.pose());
            }
            case ServerPacket.Attributes p -> {
                writeVarInt(out, 87);
                out.writeInt(p.entityId());
                writeVarInt(out, p.values().size());
                for (Map.Entry<String, Double> entry : p.values().entrySet()) {
                    writeString(out, entry.getKey());
                    out.writeDouble(entry.getValue());
                }
            }
            case ServerPacket.Effect p -> {
                writeVarInt(out, 88);
                out.writeInt(p.entityId());
                writeString(out, p.type().getName().toString());
                out.writeInt(p.amplifier());
                out.writeInt(p.durationTicks());
            }
            case ServerPacket.RemoveEffect p -> {
                writeVarInt(out, 89);
                out.writeInt(p.entityId());
                writeString(out, p.type().getName().toString());
            }
            case ServerPacket.Passengers p -> {
                writeVarInt(out, 90);
                out.writeInt(p.vehicleId());
                writeInts(out, p.passengers());
            }
            case ServerPacket.EntityStatus p -> {
                writeVarInt(out, 91);
                out.writeInt(p.entityId());
                out.writeInt(p.status());
            }
            case ServerPacket.ChunkLoad p -> {
                writeVarInt(out, 92);
                out.writeInt(p.chunkX());
                out.writeInt(p.chunkZ());
                out.writeInt(p.minY());
                writeSections(out, p.sections());
            }
            case ServerPacket.ChunkUnload p -> {
                writeVarInt(out, 93);
                out.writeInt(p.chunkX());
                out.writeInt(p.chunkZ());
            }
            case ServerPacket.BlockChange p -> {
                writeVarInt(out, 94);
                writeBlockPos(out, p.position());
                writeVarInt(out, p.stateId());
            }
            case ServerPacket.MultiBlockChange p -> {
                writeVarInt(out, 95);
                writeVarInt(out, p.changes().size());
                for (ServerPacket.BlockChange change : p.changes()) {
                    writeBlockPos(out, change.position());
                    writeVarInt(out, change.stateId());
                }
            }
            case ServerPacket.BlockChangeAck p -> {
                writeVarInt(out, 96);
                out.writeInt(p.sequence());
            }
            case ServerPacket.OpenWindow p -> {
                writeVarInt(out, 97);
                out.writeInt(p.windowId());
                out.writeInt(p.menuType());
            }
            case ServerPacket.CloseWindow p -> {
                writeVarInt(out, 98);
                out.writeInt(p.windowId());
            }
            case ServerPacket.WindowItems p -> {
                writeVarInt(out, 99);
                out.writeInt(p.windowId());
                out.writeInt(p.stateId());
                writeVarInt(out, p.items().size());
                for (ItemStack item : p.items()) {
                    writeItem(out, item);
                }
                writeItem(out, p.carried());
            }
            case ServerPacket.SetSlot p -> {
                writeVarInt(out, 100);
                out.writeInt(p.windowId());
                out.writeInt(p.stateId());
                out.writeInt(p.slot());
                writeItem(out, p.item());
            }
            case ServerPacket.SetPlayerSlot p -> {
                writeVarInt(out, 101);
                out.writeInt(p.slot());
                writeItem(out, p.item());
            }
            case ServerPacket.SetCursor p -> {
                writeVarInt(out, 102);
                writeItem(out, p.item());
            }
            case ServerPacket.Other p -> {
                writeVarInt(out, 103);
                writeString(out, p.type());
            }
        }
    }

    private static ServerPacket readServer(DataInput in, int id) throws IOException {
        return switch (id) {
            case 64 -> new ServerPacket.Transaction(in.readInt());
            case 65 -> new ServerPacket.KeepAlive(in.readLong());
            case 66 -> new ServerPacket.JoinGame(in.readInt(), readEnum(in, GameMode.class, GameMode.SURVIVAL),
                    in.readInt(), in.readInt(), in.readInt());
            case 67 -> new ServerPacket.Respawn(readEnum(in, GameMode.class, GameMode.SURVIVAL), in.readInt(),
                    in.readInt());
            case 68 -> new ServerPacket.Teleport(in.readInt(), readVec(in), in.readFloat(), in.readFloat(),
                    in.readInt());
            case 69 -> new ServerPacket.Rotation(in.readFloat(), in.readBoolean(), in.readFloat(), in.readBoolean());
            case 70 -> {
                int b = in.readByte();
                yield new ServerPacket.Abilities(bit(b, 0), bit(b, 1), bit(b, 2), bit(b, 3), in.readFloat(),
                        in.readFloat());
            }
            case 71 -> new ServerPacket.GameEvent(readString(in), in.readFloat());
            case 72 -> new ServerPacket.Health(in.readFloat(), in.readInt(), in.readFloat());
            case 73 -> new ServerPacket.Velocity(in.readInt(), readVec(in));
            case 74 -> new ServerPacket.Explosion(readVec(in), readNullableVec(in));
            case 75 -> new ServerPacket.SetCooldown(readString(in), in.readInt());
            case 76 -> new ServerPacket.HeldSlot(in.readInt());
            case 77 -> new ServerPacket.Camera(in.readInt());
            case 78 -> new ServerPacket.VehicleMove(readVec(in), in.readFloat(), in.readFloat());
            case 79 -> new ServerPacket.WorldBorderCenter(in.readDouble(), in.readDouble());
            case 80 -> new ServerPacket.WorldBorderSize(in.readDouble());
            case 81 -> new ServerPacket.ViewDistance(in.readInt());
            case 82 -> {
                int entityId = in.readInt();
                UUID uuid = in.readBoolean() ? readUuid(in) : null;
                EntityType type = entityType(readString(in));
                yield new ServerPacket.SpawnEntity(entityId, uuid, type, readVec(in));
            }
            case 83 -> new ServerPacket.RemoveEntities(readInts(in));
            case 84 -> new ServerPacket.EntityMove(in.readInt(), in.readDouble(), in.readDouble(), in.readDouble(),
                    in.readBoolean());
            case 85 -> new ServerPacket.EntityPosition(in.readInt(), readVec(in), in.readBoolean(), in.readInt());
            case 86 -> {
                int entityId = in.readInt();
                Byte flags = in.readBoolean() ? in.readByte() : null;
                yield new ServerPacket.Metadata(entityId, flags, readNullableString(in));
            }
            case 87 -> {
                int entityId = in.readInt();
                int count = readVarInt(in);
                Map<String, Double> values = new HashMap<>();
                for (int i = 0; i < count; i++) {
                    values.put(readString(in), in.readDouble());
                }
                yield new ServerPacket.Attributes(entityId, Map.copyOf(values));
            }
            case 88 -> new ServerPacket.Effect(in.readInt(), potion(readString(in)), in.readInt(), in.readInt());
            case 89 -> new ServerPacket.RemoveEffect(in.readInt(), potion(readString(in)));
            case 90 -> new ServerPacket.Passengers(in.readInt(), readInts(in));
            case 91 -> new ServerPacket.EntityStatus(in.readInt(), in.readInt());
            case 92 -> new ServerPacket.ChunkLoad(in.readInt(), in.readInt(), in.readInt(), readSections(in));
            case 93 -> new ServerPacket.ChunkUnload(in.readInt(), in.readInt());
            case 94 -> new ServerPacket.BlockChange(readBlockPos(in), readVarInt(in));
            case 95 -> {
                int count = readVarInt(in);
                List<ServerPacket.BlockChange> changes = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    changes.add(new ServerPacket.BlockChange(readBlockPos(in), readVarInt(in)));
                }
                yield new ServerPacket.MultiBlockChange(List.copyOf(changes));
            }
            case 96 -> new ServerPacket.BlockChangeAck(in.readInt());
            case 97 -> new ServerPacket.OpenWindow(in.readInt(), in.readInt());
            case 98 -> new ServerPacket.CloseWindow(in.readInt());
            case 99 -> {
                int windowId = in.readInt();
                int stateId = in.readInt();
                int count = readVarInt(in);
                List<ItemStack> items = new ArrayList<>(count);
                for (int i = 0; i < count; i++) {
                    items.add(readItem(in));
                }
                yield new ServerPacket.WindowItems(windowId, stateId, java.util.Collections.unmodifiableList(items),
                        readItem(in));
            }
            case 100 -> new ServerPacket.SetSlot(in.readInt(), in.readInt(), in.readInt(), readItem(in));
            case 101 -> new ServerPacket.SetPlayerSlot(in.readInt(), readItem(in));
            case 102 -> new ServerPacket.SetCursor(readItem(in));
            case 103 -> new ServerPacket.Other(readString(in));
            default -> throw new IOException("Unknown server packet id " + id);
        };
    }

    private static void writePrediction(DataOutput out, PredictionUpdate update) throws IOException {
        writeString(out, update.source());
        out.writeDouble(update.offset());
        writeVec(out, update.from());
        writeVec(out, update.to());
        writeVec(out, update.actual());
        writeVec(out, update.predicted());
        writeVec(out, update.velocity());
        writeVarInt(out, update.motion().size());
        for (MotionType type : update.motion()) {
            writeEnum(out, type);
        }
        out.writeShort(bits(update.onGround(), update.lastOnGround(), update.sprinting(), update.sneaking(),
                update.gliding(), update.swimming(), update.inWater(), update.inLava(), update.horizontalCollision(),
                update.verticalCollision(), update.vehicle()));
        out.writeLong(update.nanoTime());
    }

    private static PredictionUpdate readPrediction(DataInput in) throws IOException {
        String source = readString(in);
        double offset = in.readDouble();
        Vec3 from = readVec(in);
        Vec3 to = readVec(in);
        Vec3 actual = readVec(in);
        Vec3 predicted = readVec(in);
        Vec3 velocity = readVec(in);
        int count = readVarInt(in);
        Set<MotionType> motion = EnumSet.noneOf(MotionType.class);
        for (int i = 0; i < count; i++) {
            MotionType type = readNullableEnumValue(in, MotionType.class);
            if (type != null) {
                motion.add(type);
            }
        }
        int b = in.readShort();
        return new PredictionUpdate(source, offset, from, to, actual, predicted, velocity, motion, bit(b, 0),
                bit(b, 1), bit(b, 2), bit(b, 3), bit(b, 4), bit(b, 5), bit(b, 6), bit(b, 7), bit(b, 8), bit(b, 9),
                bit(b, 10), in.readLong());
    }

    // ---------------------------------------------------------------- answers

    public static void writeAnswer(DataOutput out, Answer<?> question, @Nullable String argument,
                                   @Nullable Object value) throws IOException {
        writeVarInt(out, question.id());
        if (question.hasArgument()) {
            writeString(out, argument == null ? "" : argument);
        }
        out.writeBoolean(value != null);
        if (value == null) {
            return;
        }
        switch (value) {
            case Probes.JoinState join -> writeJoin(out, join);
            case Probes.LiveState live -> out.writeByte(bits(live.creativeOrSpectator(), live.flying(), live.gliding(),
                    live.insideVehicle(), live.swimming(), live.riptiding()));
            case Probes.MoveProbe move -> {
                out.writeShort(bits(move.onGround(), move.ice(), move.soulSand(), move.step(), move.liquid(),
                        move.climbable(), move.web(), move.bounce(), move.headBlocked(), move.levitation(),
                        move.slowFalling()));
                writeVarInt(out, move.speedLevel());
                writeVarInt(out, move.jumpLevel());
                out.writeDouble(move.movementSpeed());
            }
            case Probes.AttackProbe attack -> {
                writeUuid(out, attack.target());
                writeBox(out, attack.box());
                writeVec(out, attack.serverFeet());
                out.writeDouble(attack.eyeHeight());
                out.writeInt(attack.ping());
                out.writeDouble(attack.reach());
                out.writeBoolean(attack.insideVehicle());
                out.writeDouble(attack.targetMovement());
            }
            case Probes.EntitySize size -> {
                out.writeDouble(size.width());
                out.writeDouble(size.height());
            }
            case Boolean b -> out.writeBoolean(b);
            case Double d -> out.writeDouble(d);
            case BlockData block -> writeString(out, block.getAsString());
            default -> throw new IOException("No codec for answer " + question + ": " + value.getClass());
        }
    }

    /**
     * An answer as read back.
     *
     * @param value the answer, or an {@link Unreplayable} for a value that cannot be rebuilt without a server
     */
    public record ReadAnswer(Answer<?> question, @Nullable String argument, @Nullable Object value) {
    }

    /**
     * An answer that was recorded but cannot be rebuilt offline (block data needs a server).
     */
    public record Unreplayable(String what) {
    }

    public static ReadAnswer readAnswer(DataInput in) throws IOException {
        int id = readVarInt(in);
        Answer<?> question = Answers.byId(id);
        if (question == null) {
            throw new IOException("Unknown answer id " + id + ": the trace is newer than this build");
        }
        String argument = question.hasArgument() ? readString(in) : null;
        if (!in.readBoolean()) {
            return new ReadAnswer(question, argument, null);
        }
        Object value;
        if (question == Answers.JOIN) {
            value = readJoin(in);
        } else if (question == Answers.LIVE) {
            int b = in.readByte();
            value = new Probes.LiveState(bit(b, 0), bit(b, 1), bit(b, 2), bit(b, 3), bit(b, 4), bit(b, 5));
        } else if (question == Answers.MOVE) {
            int b = in.readShort();
            value = new Probes.MoveProbe(bit(b, 0), bit(b, 1), bit(b, 2), bit(b, 3), bit(b, 4), bit(b, 5), bit(b, 6),
                    bit(b, 7), bit(b, 8), bit(b, 9), bit(b, 10), readVarInt(in), readVarInt(in), in.readDouble());
        } else if (question == Answers.ATTACK) {
            value = new Probes.AttackProbe(readUuid(in), readBox(in), readVec(in), in.readDouble(), in.readInt(),
                    in.readDouble(), in.readBoolean(), in.readDouble());
        } else if (question == Answers.ENTITY_SIZE) {
            value = new Probes.EntitySize(in.readDouble(), in.readDouble());
        } else if (question.type() == Boolean.class) {
            value = in.readBoolean();
        } else if (question.type() == Double.class) {
            value = in.readDouble();
        } else if (question == Answers.SERVER_BLOCK) {
            value = new Unreplayable("server block " + readString(in));
        } else {
            throw new IOException("No codec for answer " + question);
        }
        return new ReadAnswer(question, argument, value);
    }

    private static void writeJoin(DataOutput out, Probes.JoinState join) throws IOException {
        out.writeInt(join.entityId());
        writeNullableEnum(out, join.gameMode());
        out.writeByte(bits(join.flying(), join.allowFlight(), join.sneaking(), join.sprinting(), join.gliding()));
        out.writeFloat(join.flySpeed());
        out.writeFloat(join.walkSpeed());
        out.writeFloat(join.health());
        out.writeInt(join.food());
        out.writeFloat(join.saturation());
        writeNullableEnum(out, join.pose());
        writeVarInt(out, join.effects().size());
        for (Probes.Effect effect : join.effects()) {
            writeString(out, effect.key());
            out.writeInt(effect.amplifier());
            out.writeInt(effect.durationTicks());
        }
        writeNullableString(out, join.brand());
        out.writeInt(join.heldSlot());
        writeVarInt(out, join.inventory().size());
        for (Map.Entry<Integer, ItemStack> entry : join.inventory().entrySet()) {
            out.writeInt(entry.getKey());
            writeItem(out, entry.getValue());
        }
    }

    private static Probes.JoinState readJoin(DataInput in) throws IOException {
        int entityId = in.readInt();
        GameMode mode = readNullableEnum(in, GameMode.class);
        int b = in.readByte();
        float flySpeed = in.readFloat();
        float walkSpeed = in.readFloat();
        float health = in.readFloat();
        int food = in.readInt();
        float saturation = in.readFloat();
        Pose pose = readNullableEnum(in, Pose.class);
        int effectCount = readVarInt(in);
        List<Probes.Effect> effects = new ArrayList<>(effectCount);
        for (int i = 0; i < effectCount; i++) {
            effects.add(new Probes.Effect(readString(in), in.readInt(), in.readInt()));
        }
        String brand = readNullableString(in);
        int heldSlot = in.readInt();
        int itemCount = readVarInt(in);
        Map<Integer, ItemStack> inventory = new HashMap<>();
        for (int i = 0; i < itemCount; i++) {
            int slot = in.readInt();
            ItemStack item = readItem(in);
            if (item != null && !item.isEmpty()) {
                inventory.put(slot, item);
            }
        }
        return new Probes.JoinState(entityId, mode, bit(b, 0), bit(b, 1), flySpeed, walkSpeed, health, food,
                saturation, pose, bit(b, 2), bit(b, 3), bit(b, 4), effects, brand, heldSlot, inventory);
    }

    // ---------------------------------------------------------------- events and outcomes

    public static void writeEvent(DataOutput out, ServerEvent event) throws IOException {
        switch (event) {
            case ServerEvent.Exempt e -> {
                out.writeByte(1);
                writeEnum(out, e.type());
                out.writeLong(e.untilMillis());
            }
            case ServerEvent.ExemptMoves e -> {
                out.writeByte(2);
                writeEnum(out, e.type());
                out.writeInt(e.moves());
                out.writeLong(e.untilMillis());
            }
            case ServerEvent.VehicleMove e -> {
                out.writeByte(3);
                out.writeDouble(e.length());
                out.writeInt(e.tick());
            }
            case ServerEvent.Decay e -> {
                out.writeByte(4);
                out.writeDouble(e.amount());
            }
            case ServerEvent.RestoreVl e -> {
                out.writeByte(5);
                writeString(out, e.checkId());
                out.writeDouble(e.vl());
            }
            case ServerEvent.Bypass e -> {
                out.writeByte(6);
                out.writeBoolean(e.on());
            }
            case ServerEvent.Prediction e -> {
                out.writeByte(7);
                out.writeBoolean(e.available());
            }
            case ServerEvent.Config e -> {
                out.writeByte(8);
                writeString(out, e.yaml());
            }
            case ServerEvent.LostPackets ignored -> out.writeByte(9);
        }
    }

    public static ServerEvent readEvent(DataInput in) throws IOException {
        int id = in.readByte();
        return switch (id) {
            case 1 -> new ServerEvent.Exempt(readEnum(in, ExemptType.class, ExemptType.JOIN), in.readLong());
            case 2 -> new ServerEvent.ExemptMoves(readEnum(in, ExemptType.class, ExemptType.JOIN), in.readInt(),
                    in.readLong());
            case 3 -> new ServerEvent.VehicleMove(in.readDouble(), in.readInt());
            case 4 -> new ServerEvent.Decay(in.readDouble());
            case 5 -> new ServerEvent.RestoreVl(readString(in), in.readDouble());
            case 6 -> new ServerEvent.Bypass(in.readBoolean());
            case 7 -> new ServerEvent.Prediction(in.readBoolean());
            case 8 -> new ServerEvent.Config(readString(in));
            case 9 -> new ServerEvent.LostPackets();
            default -> throw new IOException("Unknown event id " + id);
        };
    }

    public static void writeOutcome(DataOutput out, Outcome outcome) throws IOException {
        writeEnum(out, outcome.kind());
        writeString(out, outcome.checkId());
        out.writeDouble(outcome.value());
        writeString(out, outcome.detail());
        out.writeLong(outcome.millis());
    }

    public static Outcome readOutcome(DataInput in) throws IOException {
        return new Outcome(readEnum(in, Outcome.Kind.class, Outcome.Kind.FLAG), readString(in), in.readDouble(),
                readString(in), in.readLong());
    }

    // ---------------------------------------------------------------- PacketEvents types

    private static final int ITEM_NULL = 0;
    private static final int ITEM_EMPTY = 1;
    private static final int ITEM_STACK = 2;

    /**
     * Type and amount only: components (enchantments, names) are not recorded.
     */
    private static void writeItem(DataOutput out, @Nullable ItemStack item) throws IOException {
        if (item == null) {
            out.writeByte(ITEM_NULL);
            return;
        }
        if (item.isEmpty()) {
            out.writeByte(ITEM_EMPTY);
            return;
        }
        out.writeByte(ITEM_STACK);
        writeString(out, item.getType().getName().toString());
        writeVarInt(out, item.getAmount());
    }

    /**
     * {@code null} or {@link ItemStack#EMPTY} as recorded; an item of a type this build does not know is empty.
     */
    private static @Nullable ItemStack readItem(DataInput in) throws IOException {
        int kind = in.readByte();
        if (kind == ITEM_NULL) {
            return null;
        }
        if (kind == ITEM_EMPTY) {
            return ItemStack.EMPTY;
        }
        String name = readString(in);
        int amount = readVarInt(in);
        ItemType type = ItemTypes.getByName(name);
        if (type == null) {
            return ItemStack.EMPTY;
        }
        return ItemStack.builder().type(type).amount(amount).build();
    }

    private static EntityType entityType(String name) throws IOException {
        EntityType type = EntityTypes.getByName(name);
        if (type == null) {
            throw new IOException("Unknown entity type " + name);
        }
        return type;
    }

    private static PotionType potion(String name) throws IOException {
        PotionType type = PotionTypes.getByName(name);
        if (type == null) {
            throw new IOException("Unknown potion type " + name);
        }
        return type;
    }

    /**
     * Sections as run lengths of block state ids; empty (all air) sections cost one byte. Emptiness comes from the
     * block count the server sent with the chunk, which vanilla keeps exact.
     */
    private static void writeSections(DataOutput out, BaseChunk[] sections) throws IOException {
        writeVarInt(out, sections.length);
        for (BaseChunk section : sections) {
            if (section == null) {
                out.writeByte(0);
                continue;
            }
            if (section.isEmpty()) {
                out.writeByte(1);
                continue;
            }
            out.writeByte(2);
            int run = 0;
            int current = section.getBlockId(0, 0, 0);
            for (int index = 0; index < SECTION_BLOCKS; index++) {
                int id = section.getBlockId(index & 15, index >> 8, (index >> 4) & 15);
                if (id == current) {
                    run++;
                } else {
                    writeVarInt(out, run);
                    writeVarInt(out, current);
                    current = id;
                    run = 1;
                }
            }
            writeVarInt(out, run);
            writeVarInt(out, current);
        }
    }

    private static BaseChunk[] readSections(DataInput in) throws IOException {
        int count = readVarInt(in);
        BaseChunk[] sections = new BaseChunk[count];
        for (int i = 0; i < count; i++) {
            int kind = in.readByte();
            if (kind == 0) {
                continue;
            }
            BaseChunk section = BaseChunk.create();
            sections[i] = section;
            if (kind == 1) {
                continue;
            }
            int index = 0;
            int blocks = 0;
            while (index < SECTION_BLOCKS) {
                int run = readVarInt(in);
                int id = readVarInt(in);
                if (run <= 0 || index + run > SECTION_BLOCKS) {
                    throw new IOException("Bad chunk section run " + run + " at " + index);
                }
                if (id != 0) {
                    blocks += run;
                    for (int j = index; j < index + run; j++) {
                        section.set(j & 15, j >> 8, (j >> 4) & 15, id);
                    }
                }
                index += run;
            }
            // Setting by id leaves the block count alone: restore it, so isEmpty() answers as it did live.
            if (section instanceof Chunk_v1_18 modern) {
                modern.setBlockCount(blocks);
            }
        }
        return sections;
    }

    // ---------------------------------------------------------------- primitives

    private static int bits(boolean... flags) {
        int value = 0;
        for (int i = 0; i < flags.length; i++) {
            if (flags[i]) {
                value |= 1 << i;
            }
        }
        return value;
    }

    private static boolean bit(int value, int index) {
        return (value & (1 << index)) != 0;
    }

    private static void writeVec(DataOutput out, Vec3 vec) throws IOException {
        out.writeDouble(vec.x());
        out.writeDouble(vec.y());
        out.writeDouble(vec.z());
    }

    private static Vec3 readVec(DataInput in) throws IOException {
        return new Vec3(in.readDouble(), in.readDouble(), in.readDouble());
    }

    private static void writeNullableVec(DataOutput out, @Nullable Vec3 vec) throws IOException {
        out.writeBoolean(vec != null);
        if (vec != null) {
            writeVec(out, vec);
        }
    }

    private static @Nullable Vec3 readNullableVec(DataInput in) throws IOException {
        return in.readBoolean() ? readVec(in) : null;
    }

    private static void writeBox(DataOutput out, Box box) throws IOException {
        out.writeDouble(box.minX());
        out.writeDouble(box.minY());
        out.writeDouble(box.minZ());
        out.writeDouble(box.maxX());
        out.writeDouble(box.maxY());
        out.writeDouble(box.maxZ());
    }

    private static Box readBox(DataInput in) throws IOException {
        return new Box(in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble(),
                in.readDouble());
    }

    private static void writeBlockPos(DataOutput out, BlockPos pos) throws IOException {
        out.writeInt(pos.x());
        out.writeInt(pos.y());
        out.writeInt(pos.z());
    }

    private static BlockPos readBlockPos(DataInput in) throws IOException {
        return new BlockPos(in.readInt(), in.readInt(), in.readInt());
    }

    private static void writeUuid(DataOutput out, UUID uuid) throws IOException {
        out.writeLong(uuid.getMostSignificantBits());
        out.writeLong(uuid.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInput in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeInts(DataOutput out, int[] values) throws IOException {
        writeVarInt(out, values.length);
        for (int value : values) {
            out.writeInt(value);
        }
    }

    private static int[] readInts(DataInput in) throws IOException {
        int count = readVarInt(in);
        int[] values = new int[count];
        for (int i = 0; i < count; i++) {
            values[i] = in.readInt();
        }
        return values;
    }

    private static void writeEnum(DataOutput out, Enum<?> value) throws IOException {
        writeString(out, value.name());
    }

    private static <E extends Enum<E>> E readEnum(DataInput in, Class<E> type, E fallback) throws IOException {
        E value = readNullableEnumValue(in, type);
        return value == null ? fallback : value;
    }

    private static <E extends Enum<E>> @Nullable E readNullableEnumValue(DataInput in, Class<E> type)
            throws IOException {
        String name = readString(in);
        try {
            return Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static void writeNullableEnum(DataOutput out, @Nullable Enum<?> value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) {
            writeEnum(out, value);
        }
    }

    private static <E extends Enum<E>> @Nullable E readNullableEnum(DataInput in, Class<E> type) throws IOException {
        return in.readBoolean() ? readNullableEnumValue(in, type) : null;
    }
}
