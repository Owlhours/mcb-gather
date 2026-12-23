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

/** Something only storage had is gone when the run gets there: the run says so, it does not go and build. */
class LostFromStorageTest {
    @Test void theRunStopsAndNamesWhatItCannotGet() {
        Client c = new Client();
        BlockPos at = new BlockPos(2, 64, 0);
        c.chest(at);   // empty by now
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(at, null, "chest");
        b.read = true; b.items.put(Items.DIAMOND, 3);   // as the survey saw it
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("diamond", 3), st, Client.facts());
        for (int i = 0; i < 600 && GatherRun.current == r; i++) {
            GatherRun.tick(c.mc);
            assertFalse("walking back to the build".equals(r.phase), "went home without the diamonds; " + r.log);
        }
        assertTrue(r.endText != null && r.endText.contains("diamond"), r.endText + " " + r.log);
    }

    /** The site's chest holds it but could not be opened this time: the builder fetches from that one, so the run goes on to build. */
    @Test void whatASkippedSupplyChestHoldsIsNotLost() {
        Client c = new Client();
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box b = new Storage.Box(new BlockPos(2, 64, 0), null, "chest");
        b.read = true; b.supply = b.depot = true; b.items.put(Items.DIAMOND, 3);
        b.skipped = "it does not open";
        st.boxes.add(b);
        GatherRun r = c.run(new BlockPos(0, 64, 0), Map.of("diamond", 3), st, Client.facts());
        for (int i = 0; i < 3; i++) GatherRun.tick(c.mc);
        assertEquals("walking back to the build", r.phase, r.log.toString());
    }
}
