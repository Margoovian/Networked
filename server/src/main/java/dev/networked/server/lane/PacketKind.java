package dev.networked.server.lane;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundConfigurationAcknowledgedPacket;
import net.minecraft.network.protocol.game.ServerboundJigsawGeneratePacket;
import net.minecraft.network.protocol.game.ServerboundLockDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPaddleBoatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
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
    /** Can change far more than one player does, so it waits for the end of the tick, as does all its sender does next. */
    WAITS;

    static PacketKind of(Packet<?> packet) {
        return switch (packet) {
            case ServerboundMovePlayerPacket p -> QUIET;
            case ServerboundMoveVehiclePacket p -> QUIET;
            case ServerboundPaddleBoatPacket p -> QUIET;
            case ServerboundPlayerInputPacket p -> QUIET;
            case ServerboundAcceptTeleportationPacket p -> QUIET;
            case ServerboundChunkBatchReceivedPacket p -> QUIET;
            case ServerboundClientInformationPacket p -> QUIET;
            case ServerboundKeepAlivePacket p -> QUIET;
            case ServerboundPongPacket p -> QUIET;
            case ServerboundChatCommandPacket p -> WAITS;
            case ServerboundChatCommandSignedPacket p -> WAITS;
            case ServerboundClientCommandPacket p -> WAITS; // Respawning
            case ServerboundTeleportToEntityPacket p -> WAITS;
            case ServerboundConfigurationAcknowledgedPacket p -> WAITS;
            case ServerboundSetCommandBlockPacket p -> WAITS;
            case ServerboundSetCommandMinecartPacket p -> WAITS;
            case ServerboundSetStructureBlockPacket p -> WAITS;
            case ServerboundJigsawGeneratePacket p -> WAITS;
            case ServerboundChangeDifficultyPacket p -> WAITS;
            case ServerboundLockDifficultyPacket p -> WAITS;
            default -> ACTION;
        };
    }
}
