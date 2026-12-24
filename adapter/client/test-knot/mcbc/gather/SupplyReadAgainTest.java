package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import mcbc.Driver;
import mcbc.SupplyStock;
import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A supply container the survey opened: a later plan counts what it holds now, not what it held then. */
class SupplyReadAgainTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    private Storage st;
    private Storage.Box box;
    private Map<BlockPos, SupplyStock.Seen> seen;

    /** A supply chest the survey found 64 glass in. */
    @SuppressWarnings("unchecked")
    private Minecraft surveyed() {
        Minecraft mc = TestWorld.fresh(AT);
        BlockPos chest = AT.offset(2, 0, 0);
        TestWorld.put(chest, Blocks.CHEST.defaultBlockState());
        st = new Storage(AT, 16);
        box = new Storage.Box(chest, null, "chest");
        box.read = true;
        box.items.put(Items.GLASS, 64);
        st.boxes.add(box);
        Driver.supplies.add(chest);
        seen = (Map<BlockPos, SupplyStock.Seen>) TestWorld.get(TestWorld.make("mcbc.SupplyStock"), "SEEN");
        return mc;
    }

    @Test
    void aSupplyChestThatWasEmptiedCoversNothing() {
        Minecraft mc = surveyed();
        seen.put(box.pos, new SupplyStock.Seen(Map.of(), Map.of(), System.currentTimeMillis(), true));   // (the first build has taken them since)
        try {
            GatherRun.addSupplies(mc, st);
            assertEquals(Map.of("glass", 8), Site.notInSupplies(st, "glass", 8));
        } finally { seen.clear(); }
    }

    @Test
    void whatWasSeenBeforeTheRunLastHadItOpenDoesNotCount() {
        Minecraft mc = surveyed();
        TestClient.set(box, "atMs", System.currentTimeMillis());
        seen.put(box.pos, new SupplyStock.Seen(Map.of(), Map.of(), System.currentTimeMillis() - 1000, false));   // (as the chest was before the run put them in)
        try {
            GatherRun.addSupplies(mc, st);
            assertEquals(Map.of(), Site.notInSupplies(st, "glass", 8));
        } finally { seen.clear(); }
    }
}
