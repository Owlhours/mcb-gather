package mcbc.mixin;

import net.minecraft.util.thread.BlockableEventLoop;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Lockstep ({@link mcbc.ClientRate}): what a frame does before its ticks, between them. */
@Mixin(BlockableEventLoop.class)
public interface EventLoopInvoker {
    @Invoker("runAllTasks") void mcbc$runAllTasks();
}
