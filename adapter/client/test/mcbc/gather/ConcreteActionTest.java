package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import mcb.gather.Step;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Concrete powder into water and the concrete mined back ({@link ConcreteAction}), on a fake world: a trench at y 63, z 0. */
class ConcreteActionTest {
    final Client c = new Client();
    static final Block CONCRETE;
    static final Item SOLID, POWDER;
    static {
        new Client();   // (the game's registries)
        CONCRETE = GameFacts.block("white_concrete");
        SOLID = GameFacts.item("white_concrete");
        POWDER = GameFacts.item("white_concrete_powder");
    }
    final BlockPos stand = new BlockPos(12, 64, 1), water = new BlockPos(12, 63, 0);
    final Recipe hard = new Recipe("mcbc:harden_white_concrete", Recipe.Station.WATER, "white_concrete", 1, List.of(List.of("white_concrete_powder")), 0);
    GatherRun r;
    int drop;

    ConcreteActionTest() {
        ConcreteAction.placed = null;
        for (int x = 10; x <= 15; x++) c.put(new BlockPos(x, 63, 0), Blocks.WATER.defaultBlockState());
        c.me.at(stand);
        r = c.run(new BlockPos(0, 64, 0), Map.of("white_concrete", 3), null, Client.facts(hard));
        c.hands.place = hit -> {
            ItemStack held = c.me.getInventory().getSelectedItem();
            BlockPos into = hit.getBlockPos().relative(hit.getDirection());
            if (!(held.getItem() instanceof BlockItem) || !c.level.getBlockState(into).is(Blocks.WATER)) return;
            c.put(into, CONCRETE.defaultBlockState());   // (as the game: powder put into water is concrete at once)
            held.shrink(1);
        };
    }

    @AfterEach void clear() {
        ConcreteAction.placed = null;
        ConcreteAction.cleanupTick(c.mc);
        GatherRun.current = null;
        AimFree.digTarget = null;
    }

    void give() {
        c.me.getInventory().setItem(0, new ItemStack(Items.WOODEN_PICKAXE));
        c.me.getInventory().setItem(1, new ItemStack(POWDER, 5));
    }

    /** The world's part of a tick: the block being dug goes, the water comes back, and the drop is picked up a moment later. */
    void world() {
        BlockPos dug = AimFree.digTarget;
        AimFree.digTarget = null;
        if (dug != null && c.level.getBlockState(dug).is(CONCRETE)) {
            c.put(dug, Blocks.WATER.defaultBlockState());
            drop = 5;
        }
        if (drop > 0 && --drop == 0) c.me.getInventory().add(new ItemStack(SOLID));
    }

    ConcreteAction set(int n) { return new ConcreteAction(r, new Step.Harden(hard, n, Map.of("white_concrete_powder", n))); }

    String play(ConcreteAction a, int max) {
        for (int i = 0; i < max; i++) {
            String end = a.tick(c.mc);
            if (end != null) return end;
            world();
        }
        return null;
    }

    boolean concreteStands() {
        for (int x = 10; x <= 15; x++) if (!c.level.getBlockState(new BlockPos(x, 63, 0)).is(Blocks.WATER)) return true;
        return false;
    }

    /** Places the first block and returns with it standing. */
    ConcreteAction placedOne() {
        give();
        ConcreteAction a = set(3);
        for (int i = 0; i < 200 && ConcreteAction.placed == null; i++) assertNull(a.tick(c.mc));
        assertEquals(water, ConcreteAction.placed);
        assertTrue(concreteStands());
        return a;
    }

    @Test void makesTheAskedNumberAndLeavesTheWaterAsItWas() {
        give();
        ConcreteAction a = set(3);
        assertEquals("ok", play(a, 600));
        assertEquals(3, GatherRun.count(c.me, SOLID));
        assertEquals(2, GatherRun.count(c.me, POWDER));
        assertFalse(concreteStands());
        assertNull(ConcreteAction.placed);
        a.letGo(c.mc);
        assertFalse(c.mc.options.keyShift.isDown());
    }

    /** Baritone's "get to the block" is done beside it: the walk has to ask for the cell itself. */
    @Test void theWalkEndsOnTheStandCellNotBesideIt() {
        give();
        c.me.at(stand.west(3));
        var before = GatherBaritone.walk;
        GatherBaritone.walk = to -> c.me.at(GatherBaritone.calls.get(GatherBaritone.calls.size() - 1).startsWith("getTo") ? to.west() : to);
        try { assertEquals("ok", play(set(1), 1500)); }
        finally { GatherBaritone.walk = before; }
        assertEquals(1, GatherRun.count(c.me, SOLID));
    }

    @Test void aStoppedRunMinesBackWhatItPutDown() {
        ConcreteAction a = placedOne();
        a.stop(c.mc);
        GatherRun.current = null;   // (/mcbc stop)
        for (int i = 0; i < 20; i++) { GatherRun.tick(c.mc); world(); }
        assertFalse(concreteStands());
        assertNull(ConcreteAction.placed);
        assertFalse(ConcreteAction.cleaning());
    }

    @Test void aPausedRunToo() {
        ConcreteAction a = placedOne();
        a.stop(c.mc);
        r.state = GatherRun.State.PAUSED;
        for (int i = 0; i < 20; i++) { GatherRun.tick(c.mc); world(); }
        assertFalse(concreteStands());
    }

    @Test void walkedAwayItSaysWhereTheBlockIs() {
        ConcreteAction a = placedOne();
        a.stop(c.mc);
        GatherRun.current = null;
        c.me.at(new BlockPos(30, 64, 0));
        GatherRun.tick(c.mc);
        assertTrue(c.me.said.stream().anyMatch(m -> m.contains("still at 12, 63, 0")), c.me.said.toString());
    }

    @Test void aRunThatGoesOnMinesItFirst() {
        ConcreteAction a = placedOne();
        a.stop(c.mc);   // (lava near: the step is dropped, the run goes on)
        ConcreteAction back = new ConcreteAction(r, null);
        assertEquals("ok", play(back, 100));
        assertFalse(concreteStands());
    }

    @Test void noWaterIsSaidAndNothingPutDown() {
        for (int x = 10; x <= 15; x++) c.put(new BlockPos(x, 63, 0), Blocks.STONE.defaultBlockState());
        give();
        ConcreteAction a = set(3);
        assertEquals(ConcreteAction.NO_WATER, play(a, 5));
        assertTrue(a.noWater);
        assertEquals(5, GatherRun.count(c.me, POWDER));
    }

    @Test void aColourThatCannotBeHadIsDroppedFromTheGoalAndTheBuild() {
        r = c.run(new BlockPos(0, 64, 0), Map.of("black_concrete", 2, "white_concrete", 3), null, Client.facts(hard));
        r.concrete = true;
        c.me.getInventory().setItem(0, new ItemStack(Items.WOODEN_PICKAXE));
        c.me.getInventory().setItem(1, new ItemStack(POWDER, 3));
        r.startMs = 0;
        assertTrue(r.plan(c.mc).cannot().containsKey("black_concrete"), "before the start it is said like everything that can't be had");
        r.startMs = 1;   // (it runs)
        mcb.gather.Plan p = r.plan(c.mc);
        assertTrue(p.cannot().isEmpty(), p.cannot().toString());
        assertEquals(Map.of(GameFacts.item("black_concrete"), 2), r.gaps.items());
        assertTrue(r.gaps.why().containsKey(GameFacts.item("black_concrete")));
        assertFalse(r.goal().containsKey("black_concrete"));
        assertEquals("set 3 white_concrete", p.first().toString());
    }

    /** Neither a dye nor concrete burns in a furnace, so neither can be taken as fuel. */
    @Test void dyesAndConcreteAreNoFuel() {
        for (Item it : Client.FUEL.fuelItems()) {
            String id = GameFacts.id(it);
            assertFalse(id.endsWith("_dye") || id.endsWith("_concrete") || id.endsWith("_concrete_powder"), id);
        }
    }
}
