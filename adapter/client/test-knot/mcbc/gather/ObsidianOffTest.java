package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Making obsidian for builds switched off (-Dmcbc.obsidian=false); and what a kit run and its steps leave behind. */
class ObsidianOffTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);

    @AfterEach void end() { System.clearProperty("mcbc.obsidian"); OwnWalk.cancel(); RunFixture.end(); }

    private static void carry(Minecraft mc, Item... items) { int i = 0; for (Item it : items) mc.player.getInventory().setItem(i++, new ItemStack(it)); }

    private static void level(Minecraft mc) {
        TestClient.set(mc.level, "worldBorder", new net.minecraft.world.level.border.WorldBorder());
        TestClient.set(mc.level, "clientLevelData", new net.minecraft.client.multiplayer.ClientLevel.ClientLevelData(net.minecraft.world.Difficulty.NORMAL, false, false));
    }

    /** The chest with the build's obsidian is gone: the run ends and says so, it does not go and make some. */
    @Test void aBuildDoesNotMakeObsidianMidRun() {
        System.setProperty("mcbc.obsidian", "false");
        Minecraft mc = TestWorld.fresh(AT);
        level(mc);
        Storage st = new Storage(AT, 16);
        Storage.Box box = new Storage.Box(AT.offset(2, 0, 0), null, "chest");
        box.read = true;
        box.items.put(Items.OBSIDIAN, 1);
        st.boxes.add(box);
        TestWorld.put(box.pos, Blocks.STONE.defaultBlockState());
        carry(mc, Items.DIAMOND_PICKAXE, Items.WATER_BUCKET);
        GatherRun run = RunFixture.run(mc, AT.offset(40, 0, 0), AT.offset(38, 0, 0), Map.of("obsidian", 1), st);
        GatherRun.current = run;
        for (int i = 0; i < 20 && run.endText == null; i++) GatherRun.tick(mc);
        assertEquals("it is gone", box.skipped);
        assertFalse(String.valueOf(run.log).contains("make and mine"), "" + run.log);
        assertNotNull(run.endText, "still running: " + run.phase);
        assertTrue(run.endText.contains("can't get 1 obsidian"), run.endText);
    }

    /** A walk that is still on (a chest not reached in its time) ends when a step takes over that drives Baritone itself. */
    @Test void theOwnWalkerIsStoppedFirst() {
        Assumptions.assumeTrue(OwnWalk.ON);   // (OWN_WALK=on tools/test-client-knot.sh ObsidianOffTest)
        Minecraft mc = TestWorld.fresh(AT);
        level(mc);
        Storage st = new Storage(AT, 64);
        Storage.Box box = new Storage.Box(AT.offset(40, 0, 0), null, "chest");
        box.read = true;
        box.items.put(Items.WATER_BUCKET, 1);
        st.boxes.add(box);
        carry(mc, Items.BUCKET);
        GatherRun run = RunFixture.run(mc, AT.offset(60, 0, 0), AT.offset(58, 0, 0), Map.of("water_bucket", 1), st);
        GatherRun.current = run;
        for (int i = 0; i < 3; i++) GatherRun.tick(mc);
        TestClient.set(TestWorld.get(TestWorld.get(run, "action"), "v"), "walkT", 1800);
        assertTrue(OwnWalk.walking());
        int filling = 0;
        for (int i = 0; i < 20 && filling < 2; i++) {
            GatherRun.tick(mc);
            if (String.valueOf(TestWorld.get(run, "action")).startsWith("filling")) filling++;
        }
        assertEquals(2, filling, "" + run.log);
        assertFalse(OwnWalk.walking());
    }

    @Test void aKitRunsTimeIsCounted() {
        Minecraft mc = TestWorld.fresh(AT);
        level(mc);
        carry(mc, Items.OBSIDIAN);
        GatherRun run = RunFixture.run(mc, AT, AT, Map.of("obsidian", 1), null);
        java.util.function.Supplier<String> then = () -> "short";
        TestClient.set(run, "then", then);
        run.startGame = mcbc.GameTime.ms();
        run.startMs = System.currentTimeMillis();
        GatherRun.current = run;
        for (int i = 0; i < 3; i++) GatherRun.tick(mc);
        assertNotNull(run.endText);
        run.startGame = 0;
        assertEquals(run.endGame, GatherRun.describe().get("totalGameMs"));
        assertTrue(run.endGame > 0, "no end time");
    }
}
