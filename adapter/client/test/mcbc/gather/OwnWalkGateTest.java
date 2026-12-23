package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcb.bot.Nav;
import mcb.bot.WalkGate;
import mcb.bot.WalkPlan;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A door the walker left open behind it is closed only while the gather itself steers: a click turns the view and takes another slot. */
class OwnWalkGateTest {
    private static final BlockPos DOOR = new BlockPos(0, 64, -2);

    @AfterEach void clear() { GatherRun.current = null; }

    /** The walk is over, one door on it still stands open, the body is clear of it; the run is in the given state. */
    private static Client opened(String state) throws Exception {
        Client c = new Client();
        if (mcb.build.StateInfo.N == 0) mcb.build.StateInfo.init();
        var low = Blocks.OAK_DOOR.defaultBlockState();
        var up = low.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
        c.level.blocks.put(DOOR, low); c.level.blocks.put(DOOR.above(), up);
        WalkPlan.World w = (x, y, z) -> Block.getId(c.level.getBlockState(new BlockPos(x, y, z)));
        WalkPlan.Leg l = new WalkPlan.Leg();
        l.length = 3; l.xyz = new int[] {0, 64, -1, 0, 64, -2, 0, 64, -3}; l.move = new byte[] {0, Nav.GATE, 0};
        Client.set(OwnWalk.class, "gate", null, new WalkGate());
        WalkGate g = gate();
        assertEquals(WalkGate.Do.CLICK, g.step(w, l, 1, 0.5, 64, -0.5, true, false, false, 0));
        c.level.blocks.put(DOOR, low.setValue(DoorBlock.OPEN, true)); c.level.blocks.put(DOOR.above(), up.setValue(DoorBlock.OPEN, true));
        assertTrue(g.busy());
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("stone", 1), null);
        for (Object o : GatherRun.State.values()) if (o.toString().equals(state)) Client.set(GatherRun.class, "state", r, o);
        GatherRun.current = r;
        Client.set(OwnWalk.class, "active", null, false); Client.set(OwnWalk.class, "leg", null, null);
        c.me.getInventory().setItem(0, new ItemStack(Items.COBBLESTONE, 64)); c.me.getInventory().setSelectedSlot(0);
        g.cx = 99;
        return c;
    }

    private static WalkGate gate() { return (WalkGate) Client.get(OwnWalk.class, "gate", null); }

    private static void untouched(Client c) {
        assertEquals(99, gate().cx, "clicked the door");
        assertEquals(0, c.me.getInventory().getSelectedSlot(), "changed the slot");
    }

    @Test void closedWhileTheGatherRuns() throws Exception {
        Client c = opened("RUNNING");
        OwnWalk.tick(c.mc);
        assertEquals(DOOR.getX(), gate().cx);
    }

    @Test void leftToTheBuilder() throws Exception {
        Client c = opened("BUILDING");
        OwnWalk.tick(c.mc);
        untouched(c);
        assertTrue(!gate().busy(), "forgotten, not kept for later");
    }

    @Test void leftToTheOwnerInAPause() throws Exception {
        Client c = opened("PAUSED");
        GatherRun.tick(c.mc);
        untouched(c);
    }

    @Test void notWhileAPauseBegins() throws Exception {
        Client c = opened("RUNNING");
        OwnWalk.cancel();
        untouched(c);
    }

    @Test void notWithAChestOpen() throws Exception {
        Client c = opened("RUNNING");
        c.me.containerMenu = net.minecraft.world.inventory.ChestMenu.threeRows(5, c.me.getInventory(), new net.minecraft.world.SimpleContainer(27));
        OwnWalk.tick(c.mc);
        untouched(c);
        assertTrue(gate().busy(), "closed once the chest is shut");
    }
}
