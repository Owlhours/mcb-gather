package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A run whose only source of an item (a chest of the base) is gone says what it can not get; it does not go home and build without it. */
class LostSourceTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { RunFixture.end(); }

    @Test
    void theRunEndsWithWhatItCannotGet() {
        Minecraft mc = TestWorld.fresh(AT);
        Storage st = new Storage(AT, 16);
        Storage.Box box = new Storage.Box(AT.offset(2, 0, 0), null, "chest");
        box.read = true;
        box.items.put(Items.SPONGE, 1);
        st.boxes.add(box);
        TestWorld.put(box.pos, Blocks.STONE.defaultBlockState());   // (somebody took the chest away since the survey)
        GatherRun run = RunFixture.run(mc, AT.offset(40, 0, 0), AT.offset(38, 0, 0), Map.of("sponge", 1), st);
        GatherRun.current = run;
        for (int i = 0; i < 20; i++) GatherRun.tick(mc);
        assertEquals("it is gone", box.skipped);
        assertNotNull(run.endText, "still running: " + run.phase);
        assertTrue(run.endText.contains("can't get 1 sponge"), run.endText);
    }
}
