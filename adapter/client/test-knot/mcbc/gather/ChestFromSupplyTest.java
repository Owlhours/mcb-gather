package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The chest for the build site may lie in a supply container: it is fetched from there. */
class ChestFromSupplyTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void theSitesChestIsFetchedFromTheSupplyChest() {
        Minecraft mc = TestWorld.fresh(AT);
        Storage st = new Storage(AT, 16);
        Storage.Box base = new Storage.Box(AT.offset(2, 0, 0), null, "chest"), supply = new Storage.Box(AT.offset(-2, 0, 0), null, "chest");
        base.read = supply.read = supply.supply = true;
        base.items.put(Items.GLASS, 2400);   // (38 stacks: more than one load)
        supply.items.put(Items.CHEST, 3);
        st.boxes.add(base);
        st.boxes.add(supply);
        GatherRun run = RunFixture.run(mc, AT.offset(40, 0, 0), AT.offset(38, 0, 0), Map.of("glass", 2400), st);
        GatherRun.current = run;
        GatherRun.tick(mc);
        assertEquals(Map.of("chest", 2), TestWorld.get(run, "depotGoal"));
        GatherRun.tick(mc);
        assertTrue(run.phase.startsWith("taking from the chest"), "carries no chest, and is " + run.phase);
    }
}
