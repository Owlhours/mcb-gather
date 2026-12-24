package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;
import java.util.Map;
import mcb.gather.Plan;
import mcb.gather.Step;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The chest an earlier run put down at its site is no place to carry the loads for another site. */
class OldDepotTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void theLoadsAreNotCarriedToTheSiteOfAnEarlierRun() {
        Minecraft mc = TestWorld.fresh(AT);
        Storage st = new Storage(AT, 16);
        Storage.Box base = new Storage.Box(AT.offset(2, 0, 0), null, "chest"), old = new Storage.Box(AT.offset(-40, 0, 0), null, "chest");
        base.read = true;
        base.items.put(Items.GLASS, 8);
        old.read = old.depot = old.supply = true;   // (as PlaceDepot left it in the storage the next run uses again)
        st.boxes.addAll(List.of(base, old));
        GatherRun run = RunFixture.run(mc, AT.offset(40, 0, 0), AT.offset(38, 0, 0), Map.of("glass", 8), st);
        Object haul = TestWorld.call(run, "haul", mc, new Plan(List.of(new Step.Take("glass", 8)), Map.of(), Map.of(), Map.of("glass", 8)));
        assertNull(TestWorld.get(haul, "depots"), "carries them to the old site's chest, 78 blocks from this one");
    }
}
