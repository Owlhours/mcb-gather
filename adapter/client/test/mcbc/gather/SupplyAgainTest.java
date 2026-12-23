package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** Supply containers taken off the list, or emptied, since the survey do not count as covering the goal. */
class SupplyAgainTest {
    final Client c = new Client();
    final BlockPos at = new BlockPos(2, 64, 0);

    /** What is left of a goal of 64 stone after what the supply containers cover. */
    static Map<String, Integer> goal(Storage st) { return mcb.gather.StockPlan.split(Map.of("stone", 64), st.held().supplyHas(), st.held().all()).goal(); }

    Storage surveyed() {
        c.chest(at);
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(at, null, "chest");
        b.read = true;
        b.items.put(Items.STONE, 64);
        st.boxes.add(b);
        return st;
    }

    @Test void aContainerTakenOffTheListNoLongerCovers() {
        Storage st = surveyed();
        mcbc.Driver.supplies.add(at);
        GatherRun.addSupplies(c.mc, st);
        assertEquals(Map.of(), goal(st));
        mcbc.Driver.supplies.clear();   // /mcbc supply clear, then the same /mcbc gather again
        GatherRun.addSupplies(c.mc, st);
        assertEquals(Map.of("stone", 64), goal(st));
    }

    @Test void whatWasTakenOutSinceIsNotCounted() {
        Storage st = surveyed();
        mcbc.Driver.supplies.add(at);
        // the player opened it after the survey and took the stone: SupplyStock saw that
        @SuppressWarnings("unchecked") Map<BlockPos, mcbc.SupplyStock.Seen> seen = (Map<BlockPos, mcbc.SupplyStock.Seen>) Client.get(mcbc.SupplyStock.class, "SEEN", null);
        seen.put(at, new mcbc.SupplyStock.Seen(Map.of(), Map.of(), System.currentTimeMillis() + 1, false));
        try {
            GatherRun.addSupplies(c.mc, st);
            assertEquals(Map.of("stone", 64), goal(st));
        } finally { seen.clear(); }
    }

    /** On a server the last look dates from before the run's own last move: the run's count stands. */
    @Test void anOlderLookDoesNotReplaceWhatTheRunLeft() {
        Storage st = surveyed();
        mcbc.Driver.supplies.add(at);
        long now = System.currentTimeMillis();
        Client.set(Storage.Box.class, "atMs", st.boxes.get(0), now);
        @SuppressWarnings("unchecked") Map<BlockPos, mcbc.SupplyStock.Seen> seen = (Map<BlockPos, mcbc.SupplyStock.Seen>) Client.get(mcbc.SupplyStock.class, "SEEN", null);
        seen.put(at, new mcbc.SupplyStock.Seen(Map.of(), Map.of(), now - 50, false));
        try {
            GatherRun.addSupplies(c.mc, st);
            assertEquals(Map.of(), goal(st));
        } finally { seen.clear(); }
    }
}
