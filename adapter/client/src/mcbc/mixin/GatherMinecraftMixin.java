package mcbc.mixin;

import mcbc.ClientRate;
import mcbc.gather.AimFree;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Gathering's part of the client's tick: the step clock and the aim-free break. Before the builder's {@link MinecraftMixin}
 *  at the same places (priority): a tick that is skipped is no tick for the bot either. */
@Mixin(value = Minecraft.class, priority = 900)
public abstract class GatherMinecraftMixin {
    @Inject(method = "runTick", at = @At("HEAD"))
    private void mcbc$frame(CallbackInfo ci) { ClientRate.frame(); }

    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void mcbc$skipTick(CallbackInfo ci) { if (ClientRate.skipTick((Minecraft) (Object) this)) ci.cancel(); }   // lock mode only

    @Inject(method = "handleKeybinds", at = @At("HEAD"))
    private void mcbc$aim(CallbackInfo ci) { AimFree.apply((Minecraft) (Object) this); }

    /** The dig step's attack counts as the button held, as the bot's does (Driver.attackArg). */
    @ModifyArg(method = "handleKeybinds", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;continueAttack(Z)V"))
    private boolean mcbc$dig(boolean down) { return AimFree.attackArg(down); }
}
