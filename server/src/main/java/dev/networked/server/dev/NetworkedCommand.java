package dev.networked.server.dev;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.networked.server.ServerConfig;
import dev.networked.server.lane.Cost;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/** {@code /networked status}, and when {@code devTools} is on, {@code /networked ticklag <ms>} and {@code /networked ping <ms> [players]}. */
public final class NetworkedCommand {
    private static final int MAX_MILLIS = 2000;

    private NetworkedCommand() {}

    public static void register(RegisterCommandsEvent event) {
        var command = Commands.literal("networked").requires(source -> source.hasPermission(Commands.LEVEL_ADMINS))
                .then(Commands.literal("status").executes(NetworkedCommand::showStatus));
        if (ServerConfig.DEV_TOOLS.get()) {
            addDevTools(command);
        }
        event.getDispatcher().register(command);
    }

    private static int showStatus(CommandContext<CommandSourceStack> context) {
        Cost.Shares cost = Cost.shares();
        context.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "Networked! used %.1f%% of the server's "
                + "time in the last %.0f s: %.1f%% extra player ticks, %.1f%% sending results, %.1f%% looking for work. Player ticks made up for: %d, lost: %d", 100 * cost.total(),
                cost.seconds(), 100 * cost.extraTicks(), 100 * cost.results(), 100 * cost.looking(), cost.ticksMadeUp(), cost.ticksLost())), false);
        return 1;
    }

    private static void addDevTools(LiteralArgumentBuilder<CommandSourceStack> command) {
        command
                .then(Commands.literal("ticklag").then(Commands.argument("ms", IntegerArgumentType.integer(0, MAX_MILLIS))
                        .executes(context -> setTickLag(context, true))
                        .then(Commands.literal("frozen").executes(context -> setTickLag(context, false)))))
                .then(Commands.literal("ping").then(Commands.argument("ms", IntegerArgumentType.integer(0, MAX_MILLIS)).executes(context -> {
                    int millis = IntegerArgumentType.getInteger(context, "ms");
                    LagSimulator.setPing(context.getSource().getServer(), millis);
                    context.getSource().sendSuccess(() -> Component.literal("Added " + millis + " ms of ping"), true);
                    return 1;
                }).then(Commands.argument("players", EntityArgument.players()).executes(context -> {
                    int millis = IntegerArgumentType.getInteger(context, "ms");
                    var players = EntityArgument.getPlayers(context, "players");
                    players.forEach(player -> LagSimulator.setPing(player, millis));
                    context.getSource().sendSuccess(() -> Component.literal("Added " + millis + " ms of ping for " + players.size() + " player(s)"), true);
                    return players.size();
                }))));
    }

    private static int setTickLag(CommandContext<CommandSourceStack> context, boolean spread) {
        int millis = IntegerArgumentType.getInteger(context, "ms");
        LagSimulator.setTickLag(millis, spread);
        context.getSource().sendSuccess(() -> Component.literal("Each server tick now takes at least " + millis + " ms"
                + (spread ? ", spread over all entities" : ", in one piece")), true);
        return 1;
    }
}
