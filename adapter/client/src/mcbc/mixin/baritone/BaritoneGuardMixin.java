package mcbc.mixin.baritone;

import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Baritone's path search beside a container a gathering run's survey did not reach: placing there, and breaking
 * something built there, is priced impossible; breaking natural ground there a hundred times its cost, so it is taken only
 * when there is no other way (the bot is never held by the guard). The cells the guard keeps one by one (the shell round a
 * portal in the Nether) are impossible both ways: from under the landing Baritone wanted up through its floor, was refused,
 * and planned the same again until the run was over. The released Baritone's method names are obfuscated:
 * {@code a} is the cost of placing, {@code b} the break cost multiplier (the build of Baritone for 26.2 this is compiled against). With a build that
 * renamed them this does nothing (require 0); the guard still refuses the breaks and placements themselves.
 */
@Pseudo
@Mixin(targets = "baritone.pathing.movement.CalculationContext", remap = false)
abstract class BaritoneGuardMixin {
    private static final String COST = "(IIILnet/minecraft/world/level/block/state/BlockState;)D";

    @Inject(method = {"a" + COST, "costOfPlacingAt"}, at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void mcbc$place(int x, int y, int z, BlockState current, CallbackInfoReturnable<Double> cir) {
        if (mcbc.gather.BaseGuard.keepsCell(x, y, z) || mcbc.gather.BaseGuard.chestForbidsPlace(x, y, z)) cir.setReturnValue(1000000.0);
    }

    @Inject(method = {"b" + COST, "breakCostMultiplierAt"}, at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void mcbc$breakBuilt(int x, int y, int z, BlockState current, CallbackInfoReturnable<Double> cir) {
        if (mcbc.gather.BaseGuard.keepsCell(x, y, z) || mcbc.gather.BaseGuard.chestForbids(x, y, z, current) || mcbc.gather.BaseGuard.notThisWay(x, y, z)) cir.setReturnValue(1000000.0);
    }

    @Inject(method = {"b" + COST, "breakCostMultiplierAt"}, at = @At("RETURN"), cancellable = true, require = 0, remap = false)
    private void mcbc$breakGround(int x, int y, int z, BlockState current, CallbackInfoReturnable<Double> cir) {
        if (mcbc.gather.BaseGuard.chestCovers(x, y, z)) cir.setReturnValue(cir.getReturnValueD() * 100);
    }
}
