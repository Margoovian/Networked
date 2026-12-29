package dev.networked.server.dev;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.networked.server.ServerConfig;
import dev.networked.server.lane.Cost;
import java.util.Collection;
import java.util.Locale;
import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * {@code /networked status}, and when {@code devTools} is on, {@code /networked ticklag <ms> [frozen]} and
 * {@code /networked ping <ms> [players]}.
 */
public final class NetworkedCommand {
    private static final String MILLIS = "ms";
    private static final String PLAYERS = "players";
    private static final int MAX_MILLIS = 2000;

    private NetworkedCommand() {}

    public static void register(RegisterCommandsEvent event) {
        LiteralArgumentBuilder<CommandSourceStack> command = Commands.literal("networked")
                .requires(Commands.hasPermission(CommandPermissionLevels.LEVEL_ADMINS))
                .then(Commands.literal("status").executes(NetworkedCommand::showStatus));

        if (ServerConfig.DEV_TOOLS.get()) {
            command.then(tickLagCommand());
            command.then(pingCommand());
        }

        event.getDispatcher().register(command);
    }

    private static int showStatus(CommandContext<CommandSourceStack> context) {
        Cost.Shares cost = Cost.shares();
        context.getSource().sendSuccess(() -> Component.literal(describe(cost)), false);

        return 1;
    }

    private static String describe(Cost.Shares cost) {
        String format = "Networked! used %.1f%% of the server's time in the last %.0f s: "
                + "%.1f%% extra player ticks, %.1f%% sending results, %.1f%% looking for work. "
                + "Player ticks made up for: %d, lost: %d";

        return String.format(
                Locale.ROOT,
                format,
                100 * cost.total(),
                cost.seconds(),
                100 * cost.extraTicks(),
                100 * cost.results(),
                100 * cost.looking(),
                cost.ticksMadeUp(),
                cost.ticksLost());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> tickLagCommand() {
        var frozen = Commands.literal("frozen").executes(context -> setTickLag(context, false));

        var millis = Commands.argument(MILLIS, IntegerArgumentType.integer(0, MAX_MILLIS))
                .executes(context -> setTickLag(context, true))
                .then(frozen);

        return Commands.literal("ticklag").then(millis);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> pingCommand() {
        var players = Commands.argument(PLAYERS, EntityArgument.players()).executes(NetworkedCommand::setPingOfPlayers);

        var millis = Commands.argument(MILLIS, IntegerArgumentType.integer(0, MAX_MILLIS))
                .executes(NetworkedCommand::setPingOfEveryone)
                .then(players);

        return Commands.literal("ping").then(millis);
    }

    private static int setTickLag(CommandContext<CommandSourceStack> context, boolean spread) {
        int millis = IntegerArgumentType.getInteger(context, MILLIS);
        LagSimulator.setTickLag(millis, spread);

        String manner = spread ? ", spread over all entities" : ", in one piece";
        String message = "Each server tick now takes at least " + millis + " ms" + manner;
        context.getSource().sendSuccess(() -> Component.literal(message), true);

        return 1;
    }

    private static int setPingOfEveryone(CommandContext<CommandSourceStack> context) {
        int millis = IntegerArgumentType.getInteger(context, MILLIS);
        LagSimulator.setPing(context.getSource().getServer(), millis);

        String message = "Added " + millis + " ms of ping";
        context.getSource().sendSuccess(() -> Component.literal(message), true);

        return 1;
    }

    private static int setPingOfPlayers(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        int millis = IntegerArgumentType.getInteger(context, MILLIS);
        Collection<ServerPlayer> players = EntityArgument.getPlayers(context, PLAYERS);
        players.forEach(player -> LagSimulator.setPing(player, millis));

        String message = "Added " + millis + " ms of ping for " + players.size() + " player(s)";
        context.getSource().sendSuccess(() -> Component.literal(message), true);

        return players.size();
    }
}
