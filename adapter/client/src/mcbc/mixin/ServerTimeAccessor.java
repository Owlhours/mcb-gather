package mcbc.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Lockstep ({@link mcbc.ClientRate}): when the server's next tick is due. */
@Mixin(MinecraftServer.class)
public interface ServerTimeAccessor {
    @Accessor("nextTickTimeNanos") void mcbc$setNextTick(long nanos);
}
