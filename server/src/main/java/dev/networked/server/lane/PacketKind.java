package dev.networked.server.lane;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.game.ServerboundJigsawGeneratePacket;
import net.minecraft.network.protocol.game.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ServerboundLockDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPaddleBoatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundSetCommandBlockPacket;
import net.minecraft.network.protocol.game.ServerboundSetCommandMinecartPacket;
import net.minecraft.network.protocol.game.ServerboundSetStructureBlockPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;

/** How the lane treats a packet. Everything not listed here, including every other mod's packets, is an action. */
enum PacketKind {
    /** Handled during the tick, and its results are sent at once. */
    ACTION,

    /** Handled during the tick, but too frequent and too dull to send anything for. */
    QUIET,

    /** Like quiet ones, but not even held back for a chunk, because it keeps the connection alive or brings the chunks. */
    UPKEEP,

    /** Can change far more than one player does, so it waits for the end of the tick, as does all its sender does next. */
    WAITS;

    static PacketKind of(Packet<?> packet) {
        if (isQuiet(packet)) {
            return QUIET;
        }

        if (isUpkeep(packet)) {
            return UPKEEP;
        }

        return waits(packet) ? WAITS : ACTION;
    }

    private static boolean isQuiet(Packet<?> packet) {
        return packet instanceof ServerboundMovePlayerPacket
                || packet instanceof ServerboundMoveVehiclePacket
                || packet instanceof ServerboundPaddleBoatPacket
                || packet instanceof ServerboundPlayerInputPacket
                || packet instanceof ServerboundAcceptTeleportationPacket;
    }

    private static boolean isUpkeep(Packet<?> packet) {
        return packet instanceof ServerboundClientInformationPacket
                || packet instanceof ServerboundKeepAlivePacket
                || packet instanceof ServerboundPongPacket;
    }

    private static boolean waits(Packet<?> packet) {
        return packet instanceof ServerboundChatCommandPacket
                || packet instanceof ServerboundClientCommandPacket // Respawning
                || packet instanceof ServerboundTeleportToEntityPacket
                || packet instanceof ServerboundSetCommandBlockPacket
                || packet instanceof ServerboundSetCommandMinecartPacket
                || packet instanceof ServerboundSetStructureBlockPacket
                || packet instanceof ServerboundJigsawGeneratePacket
                || packet instanceof ServerboundChangeDifficultyPacket
                || packet instanceof ServerboundLockDifficultyPacket;
    }
}
