package dev.networked.server.lane;

import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundClientInformationPacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundChangeGameModePacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundConfigurationAcknowledgedPacket;
import net.minecraft.network.protocol.game.ServerboundDebugSubscriptionRequestPacket;
import net.minecraft.network.protocol.game.ServerboundJigsawGeneratePacket;
import net.minecraft.network.protocol.game.ServerboundLockDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPaddleBoatPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.network.protocol.game.ServerboundSetCommandBlockPacket;
import net.minecraft.network.protocol.game.ServerboundSetCommandMinecartPacket;
import net.minecraft.network.protocol.game.ServerboundSetGameRulePacket;
import net.minecraft.network.protocol.game.ServerboundSetStructureBlockPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.network.protocol.game.ServerboundTestInstanceBlockActionPacket;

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
        return switch (packet) {
            case ServerboundMovePlayerPacket ignored -> QUIET;
            case ServerboundMoveVehiclePacket ignored -> QUIET;
            case ServerboundPaddleBoatPacket ignored -> QUIET;
            case ServerboundPlayerInputPacket ignored -> QUIET;
            case ServerboundAcceptTeleportationPacket ignored -> QUIET;
            case ServerboundClientTickEndPacket ignored -> QUIET;
            case ServerboundPlayerLoadedPacket ignored -> QUIET;
            case ServerboundDebugSubscriptionRequestPacket ignored -> QUIET;
            case ServerboundChunkBatchReceivedPacket ignored -> UPKEEP;
            case ServerboundClientInformationPacket ignored -> UPKEEP;
            case ServerboundKeepAlivePacket ignored -> UPKEEP;
            case ServerboundPongPacket ignored -> UPKEEP;

            case ServerboundChatCommandPacket ignored -> WAITS;
            case ServerboundChatCommandSignedPacket ignored -> WAITS;
            case ServerboundClientCommandPacket ignored -> WAITS; // Respawning
            case ServerboundTeleportToEntityPacket ignored -> WAITS;
            case ServerboundConfigurationAcknowledgedPacket ignored -> WAITS;
            case ServerboundSetCommandBlockPacket ignored -> WAITS;
            case ServerboundSetCommandMinecartPacket ignored -> WAITS;
            case ServerboundSetStructureBlockPacket ignored -> WAITS;
            case ServerboundJigsawGeneratePacket ignored -> WAITS;
            case ServerboundTestInstanceBlockActionPacket ignored -> WAITS;
            case ServerboundChangeGameModePacket ignored -> WAITS;
            case ServerboundSetGameRulePacket ignored -> WAITS;
            case ServerboundChangeDifficultyPacket ignored -> WAITS;
            case ServerboundLockDifficultyPacket ignored -> WAITS;

            default -> ACTION;
        };
    }
}
