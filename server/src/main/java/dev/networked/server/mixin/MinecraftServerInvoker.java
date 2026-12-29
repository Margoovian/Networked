package dev.networked.server.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Opens up the way in which the server runs a task: it logs an error in it and goes on. */
@Mixin(MinecraftServer.class)
public interface MinecraftServerInvoker {
    @Invoker("doRunTask")
    void networked$doRunTask(TickTask task);
}
