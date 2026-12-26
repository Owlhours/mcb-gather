package mcbc.mixin.baritone;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Baritone takes the quickest tool; a silk touch pickaxe brings stone where cobblestone is gathered. While a gathering run is on it counts
 * as very slow for the blocks it spoils, when something else carried will do ({@link mcbc.gather.SilkTool}). The released Baritone's name
 * for the speed is {@code a} (26.2 of 20260813), the source's {@code calculateSpeedVsBlock}; with other names this does nothing (require 0).
 */
@Pseudo
@Mixin(targets = "baritone.utils.ToolSet", remap = false)
abstract class BaritoneToolMixin {
    private static final String SPEED = "(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/block/state/BlockState;)D";

    @Inject(method = {"a" + SPEED, "calculateSpeedVsBlock" + SPEED}, at = @At("RETURN"), cancellable = true, require = 0, remap = false)
    private static void mcbc$speed(ItemStack tool, BlockState block, CallbackInfoReturnable<Double> cir) {
        if (cir.getReturnValueD() > 0 && mcbc.gather.SilkTool.spoilsNow(tool, block)) cir.setReturnValue(cir.getReturnValueD() * 0.001);
    }
}
