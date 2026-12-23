package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import mcbc.SupplyStock;
import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The base guard in the game's own hands (BaseGuardMixin), before the builder's look at what is clicked (SupplyClickMixin). */
class GuardMixinTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);
    private Minecraft mc;

    @BeforeEach void world() { mc = TestWorld.fresh(AT); }

    @AfterEach void clear() { BaseGuard.clear(); }

    private InteractionResult use(BlockPos p) {
        try { return mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(p), Direction.UP, p, false)); }
        catch (NullPointerException noServer) { return null; }   // (allowed: it goes on to send the packet)
    }

    /** Sneaking, with a block in hand, on a chest in the base: refused, and the chest is not taken for one about to open. Without a guard it is. */
    @Test void aUseTheBaseGuardRefusesIsNotNoted() {
        BlockPos p = AT.offset(1, 0, 0);
        TestWorld.put(p, Blocks.CHEST.defaultBlockState());
        mc.player.input = new ClientInput();
        mc.player.input.keyPresses = new Input(false, false, false, false, false, true, false);
        TestClient.set(SupplyStock.class, null, "clicked", null);
        TestClient.set(SupplyStock.class, null, "world", mc.level);
        mc.player.getInventory().setItem(0, new ItemStack(Items.DIRT, 64));
        BaseGuard.set(new BaseGuard(0, 0, 20, 20, false, null, null));
        assertSame(InteractionResult.FAIL, use(p));
        assertNull(clicked());
        BaseGuard.clear();
        use(p);
        assertEquals(p, clicked());
    }

    @Test void noBreakInTheBase() {
        BlockPos p = AT.offset(1, -1, 0);
        BaseGuard.set(new BaseGuard(0, 0, 20, 20, false, null, null));
        assertEquals(false, mc.gameMode.startDestroyBlock(p, Direction.UP));
        assertEquals(false, mc.gameMode.continueDestroyBlock(p, Direction.UP));
        assertEquals(false, mc.gameMode.destroyBlock(p));
    }

    private static Object clicked() {
        try { var f = SupplyStock.class.getDeclaredField("clicked"); f.setAccessible(true); return f.get(null); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
}
