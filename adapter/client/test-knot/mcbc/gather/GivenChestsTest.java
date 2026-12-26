package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import mcb.schem.Schem;
import mcbc.Driver;
import mcbc.GatherBridge;
import mcbc.TestPlayer;
import mcbc.TestServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The bot takes from the chests the player named and from natural ones; the player's others stay shut. */
class GivenChestsTest {
    @AfterEach void end() { RunFixture.end(); System.clearProperty("mcbc.takeFrom"); }

    private static Schem planks() {
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        return new Schem(1, 1, 1, new char[] {(char) Block.getId(Blocks.OAK_PLANKS.defaultBlockState())});
    }

    /** Surveys (the player is put beside each chest it goes to) and gives what it knows then. */
    private static Storage survey(Site s) {
        TestPlayer.onGoal = g -> { if (g instanceof baritone.api.pathing.goals.GoalGetToBlock b) TestPlayer.stand(s.mc.player, b.getGoalPos().offset(-1, 0, 0)); };
        assertNull(GatherRun.survey(s.mc, "test", planks(), s.at(6, 0, 6), 24, st -> { }));
        for (int i = 0; i < 400 && GatherRun.current != null; i++) GatherRun.tick(s.mc);
        assertNull(GatherRun.current, "still surveying");
        return Storage.last;
    }

    @Test
    void onlyTheNamedOneIsOpened() {
        Site s = new Site();
        Site.chest(s.at(5, 0, 0), Items.OAK_PLANKS, 10);
        Site.chest(s.at(10, 0, 0), Items.OAK_PLANKS, 64);
        Driver.supplies.add(s.at(5, 0, 0));
        Storage st = survey(s);
        assertTrue(st.box(s.at(5, 0, 0)).read);
        assertFalse(st.box(s.at(10, 0, 0)).read, "a chest of the player's that was not named was opened");
        assertEquals(1, st.leftAlone());
        assertEquals(10, st.held().all().get("oak_planks"));
        st.setBase(24);   // (as the run does when it starts)
        assertTrue(st.hasBase && st.inBase(st.box(s.at(10, 0, 0)).pos.getX(), s.home.getZ(), 0), "it is still the base: nothing is dug there");
    }

    /** Named after the survey: another look, not "nothing in it"; taken off the list: left alone again. */
    @Test
    void theListIsAsItIsNow() {
        Site s = new Site();
        BlockPos a = s.at(5, 0, 0), b = s.at(10, 0, 0);
        Site.chest(a, Items.OAK_PLANKS, 10);
        Site.chest(b, Items.OAK_PLANKS, 64);
        Driver.supplies.add(a);
        Storage st = survey(s);
        TestPlayer.stand(s.mc.player, s.home);
        assertEquals(st, Storage.recent(s.home, 24));
        Driver.supplies.add(b);
        assertNull(Storage.recent(s.home, 24), "the chest named since has not been looked into");
        assertFalse(st.knowsGiven());
        Driver.supplies.clear();
        GatherRun.addSupplies(s.mc, st);
        assertNull(st.held().all().get("oak_planks"), "a chest taken off the list is still counted on");
    }

    /** A chest with a loot table nobody has opened: not the player's, and no base either. */
    @Test
    void aNaturalChestIsFairToUse() {
        Site s = new Site();
        BlockPos p = s.at(8, 0, 0);
        Site.put(p, Blocks.CHEST);
        ((RandomizableContainer) TestServer.level().getBlockEntity(p)).setLootTable(BuiltInLootTables.VILLAGE_PLAINS_HOUSE, 7);
        Storage st = Storage.find(s.mc, s.home, 24);
        assertTrue(st.knowsNatural());
        assertTrue(st.box(p).given && st.box(p).natural);
        assertEquals(0, st.leftAlone());
        st.box(p).read = true;
        st.setBase(24);
        assertFalse(st.hasBase);
    }

    /** A named chest on the upper floor, where the build can't fetch from it: carried from, not a reason to refuse. */
    @Test
    void aNamedChestOutOfTheBuildsReachIsCarriedFrom() {
        Site s = new Site();
        for (int x = 2; x < 9; x++) for (int z = -3; z < 4; z++) Site.put(s.at(x, 7, z), Blocks.STONE);
        BlockPos up = s.at(5, 8, 0);
        Site.chest(up, Items.OAK_PLANKS, 5);
        Driver.supplies.add(up);
        assertTrue(GatherBridge.feeds(s.mc, "t", planks(), s.at(6, 0, 6)).isEmpty());
        Storage st = new Storage(s.home, 24);
        Site.known(st, up, Items.OAK_PLANKS, 5);
        GatherRun.Preview p = GatherRun.prepare(s.mc, "t", planks(), s.at(6, 0, 6), st);
        assertNull(p.error());
        assertFalse(st.box(up).supply);
        assertTrue(p.plan().take().getOrDefault("oak_planks", 0) >= 1, "the plank for the build is taken from up there: " + p.plan());   // (and some for a pickaxe)
    }

    @Test
    void switchedToAllItTakesFromEverything() {
        System.setProperty("mcbc.takeFrom", "all");
        Site s = new Site();
        Site.chest(s.at(5, 0, 0), Items.OAK_PLANKS, 10);
        assertEquals(10, survey(s).held().all().get("oak_planks"));
    }
}
