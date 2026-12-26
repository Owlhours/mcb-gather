package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.gather.Recipe;
import mcb.gather.Step;
import mcb.schem.Schem;
import mcbc.MenuRig;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The crafting and smelting steps on real menus ({@link MenuRig}): the action's own ticks, a server tick after each. */
class StationMenusTest {
    private static GameFacts facts;

    @BeforeAll
    static void server() {
        TestServer.get();
        mcb.mc.BlockFacts.install();
        MenuRig r = new MenuRig();
        String[] why = new String[1];
        facts = GameFacts.read(r.mc, why);
        assertNotNull(facts, why[0]);
    }

    private static ItemStack st(Item i, int n) { return new ItemStack(i, n); }

    private static GatherRun run(MenuRig r, Map<String, Integer> goal) throws Exception {
        Constructor<?> k = null;
        for (Constructor<?> c : GatherRun.class.getDeclaredConstructors()) if (c.getParameterCount() == 8) k = c;
        k.setAccessible(true);
        return (GatherRun) k.newInstance("test", new Schem(1, 1, 1, new char[1]), r.feet.offset(500, 0, 500), r.feet, goal, new LinkedHashMap<String, String>(), facts, null);
    }

    /** The planner's recipe with this id, as the game's facts have it. */
    private static Recipe recipe(String id) throws Exception {
        var f = mcb.gather.Planner.class.getDeclaredField("byOutput");
        f.setAccessible(true);
        for (Object l : ((Map<?, ?>) f.get(facts.planner)).values()) for (Object o : (List<?>) l) if (((Recipe) o).id().equals("minecraft:" + id)) return (Recipe) o;
        throw new IllegalArgumentException(id);
    }

    private static Step.Craft craft(String id, int times) throws Exception { return new Step.Craft(recipe(id), times); }

    private static Step.Smelt smelt(String id, int times, String fuel, int n) throws Exception { return new Step.Smelt(recipe(id), times, fuel, n); }

    /** The action for a step; {@code opened}: its station's menu is open already. */
    private static Object action(GatherRun g, Step s, boolean opened) throws Exception {
        for (Class<?> c : GatherRun.class.getDeclaredClasses()) {
            if (!c.getSimpleName().equals(s instanceof Step.Craft ? "CraftAction" : "SmeltAction")) continue;
            Constructor<?> k = c.getDeclaredConstructors()[0];
            k.setAccessible(true);
            Object a = k.newInstance(g, s);
            if (opened) TestClient.set(a, "sub", "opened");
            return a;
        }
        throw new IllegalStateException();
    }

    private static String tick(MenuRig r, Object a) throws Exception {
        java.lang.reflect.Method m = null;
        for (Class<?> c = a.getClass(); m == null; c = c.getSuperclass())
            for (var d : c.getDeclaredMethods()) if (d.getName().equals("tick") && !java.lang.reflect.Modifier.isAbstract(d.getModifiers())) m = d;
        m.setAccessible(true);
        try {
            String s = (String) m.invoke(a, r.mc);
            r.serverTick();
            return s;
        } catch (java.lang.reflect.InvocationTargetException e) { throw (Exception) e.getCause(); }
    }

    /** Runs the action to its end: what it said. */
    private static String run(MenuRig r, Object a, int max) throws Exception {
        for (int i = 0; i < max; i++) { String s = tick(r, a); if (s != null) return s; }
        return "still busy after " + max + " ticks";
    }

    private static String craftAt(MenuRig r, GatherRun g, Step.Craft c) throws Exception {
        BlockPos table = r.feet.east(2);
        r.block(table, Blocks.CRAFTING_TABLE).open(table);
        return run(r, action(g, c, true), 200);
    }

    // ---- plain cases

    @Test
    void planksFromLogsInTheInventoryGrid() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.OAK_LOG, 9));
        assertEquals("ok", run(r, action(run(r, Map.of()), craft("oak_planks", 7), false), 200));
        assertEquals(28, r.has(Items.OAK_PLANKS));
        assertEquals(2, r.has(Items.OAK_LOG));
    }

    @Test
    void aStackOfDoorsAtTheTable() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.OAK_PLANKS, 64)).give(12, st(Items.OAK_PLANKS, 60));
        assertEquals("ok", craftAt(r, run(r, Map.of()), craft("oak_door", 20)));
        assertEquals(60, r.has(Items.OAK_DOOR));
        assertEquals(4, r.has(Items.OAK_PLANKS));
        assertSame(r.server.inventoryMenu, r.server.containerMenu, "table closed");
    }

    @Test
    void cakeGivesTheBucketsBack() throws Exception {
        MenuRig r = new MenuRig().give(0, st(Items.MILK_BUCKET, 1)).give(1, st(Items.MILK_BUCKET, 1)).give(2, st(Items.MILK_BUCKET, 1)).give(3, st(Items.MILK_BUCKET, 1))
            .give(4, st(Items.MILK_BUCKET, 1)).give(5, st(Items.MILK_BUCKET, 1)).give(6, st(Items.SUGAR, 9)).give(7, st(Items.EGG, 2)).give(8, st(Items.WHEAT, 6));
        assertEquals("ok", craftAt(r, run(r, Map.of()), craft("cake", 2)));
        assertEquals(1, r.has(Items.CAKE));
        assertEquals(3, r.has(Items.BUCKET));
        assertEquals(3, r.has(Items.MILK_BUCKET));
    }

    @Test
    void eightStoneOnOneCoal() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.COBBLESTONE, 20)).give(4, st(Items.COAL, 3));
        BlockPos f = r.feet.east(2);
        r.block(f, Blocks.FURNACE).open(f);
        assertEquals("ok", run(r, action(run(r, Map.of()), smelt("stone", 8, "coal", 1), true), 3000));
        assertEquals(8, r.has(Items.STONE));
        assertEquals(12, r.has(Items.COBBLESTONE));
        assertEquals(2, r.has(Items.COAL));
    }

    // ---- the cases that went wrong

    @Test
    void sticksFromTwoKindsOfPlanks() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.OAK_PLANKS, 5)).give(4, st(Items.BIRCH_PLANKS, 11));
        GatherRun g = run(r, Map.of("stick", 32));
        Step s = g.plan(r.mc).first();
        assertEquals("craft stick x8 (32)", s.toString());
        assertEquals("ok", run(r, action(g, s, false), 200));
        assertEquals(20, r.has(Items.STICK));   // 5 crafts, a kind per cell; the next plan makes the rest
        assertEquals(6, r.has(Items.OAK_PLANKS) + r.has(Items.BIRCH_PLANKS));
    }

    @Test
    void elevenBedsDyed() throws Exception {
        MenuRig r = new MenuRig().give(0, st(GameFacts.item("red_dye"), 11));
        for (int i = 0; i < 11; i++) r.give(9 + i, st(GameFacts.item("white_bed"), 1));
        String end = run(r, action(run(r, Map.of()), craft("dye_red_bed", 11), false), 200);
        assertEquals("ok", end);
        assertEquals(1, r.has(GameFacts.item("red_bed")));
    }

    @Test
    void theGoalsPlanksAreNotUsedForTheTable() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.OAK_PLANKS, 10)).give(4, st(Items.BIRCH_PLANKS, 4));
        Map<String, Integer> goal = new LinkedHashMap<>();
        goal.put("oak_planks", 10);
        goal.put("crafting_table", 1);
        GatherRun g = run(r, goal);
        var plan = g.plan(r.mc);
        assertEquals("[craft crafting_table x1 (1)]", plan.steps().toString());
        assertEquals("ok", run(r, action(g, plan.first(), false), 200));
        assertEquals("[]", g.plan(r.mc).steps().toString(), "still to do after the plan's only step; carried " + GatherRun.carried(r.client));
    }

    @Test
    void aFullInventoryIsNotASuccess() throws Exception {
        MenuRig r = new MenuRig().give(0, st(Items.OAK_PLANKS, 64));
        for (int i = 1; i < 36; i++) r.give(i, st(Items.DIRT, 64));
        String end = run(r, action(run(r, Map.of()), craft("stick", 1), false), 200);
        assertEquals(0, r.has(Items.STICK));
        assertFalse("ok".equals(end), "nothing was made, the step says " + end);
    }

    @Test
    void aFurnaceStillBurningGetsItsFuel() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.COBBLESTONE, 5)).give(4, st(Items.SAND, 5)).give(5, st(Items.COAL, 2));
        BlockPos f = r.feet.east(2);
        r.block(f, Blocks.FURNACE);
        Map<String, Integer> goal = new LinkedHashMap<>();
        goal.put("stone", 5);
        goal.put("glass", 5);
        GatherRun g = run(r, goal);
        for (String step : new String[] {"smelt 5 stone (fuel 1 coal)", "smelt 5 glass (fuel 1 coal)"}) {
            Step s = g.plan(r.mc).first();
            assertEquals(step, s.toString());
            r.open(f);
            assertEquals("ok", run(r, action(g, s, true), 3000), step);
            r.serverTick();
        }
        assertEquals(5, r.has(Items.GLASS));
    }

    @Test
    void aBatchOverAStackKeepsTheRestOfTheFuel() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.COBBLESTONE, 64)).give(4, st(Items.COBBLESTONE, 36)).give(5, st(Items.COAL, 13));
        BlockPos f = r.feet.east(2);
        r.block(f, Blocks.FURNACE).open(f);
        assertEquals("ok", run(r, action(run(r, Map.of()), smelt("stone", 100, "coal", 13), true), 20000));
        assertEquals(64, r.has(Items.STONE));
        facts.planner.maxFurnaces = 1;   // (what is asked here is the fuel; over one, 36 stone are worth three more furnaces)
        var next = facts.planner.plan(Map.of("stone", 100), GatherRun.carried(r.client), Set.of("furnace"), null);
        assertEquals("[smelt 36 stone (fuel 5 coal)]", next.steps().toString());
    }

    @Test
    void charcoalFromTwoKindsOfLogs() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.OAK_LOG, 5)).give(4, st(Items.BIRCH_LOG, 11)).give(5, st(Items.COAL, 1));
        BlockPos f = r.feet.east(2);
        r.block(f, Blocks.FURNACE).open(f);
        assertEquals("ok", run(r, action(run(r, Map.of()), smelt("charcoal", 8, "coal", 1), true), 3000));
        assertEquals(8, r.has(Items.CHARCOAL));
        assertEquals(8, r.has(Items.OAK_LOG) + r.has(Items.BIRCH_LOG), "logs left in the inventory");
    }

    @Test
    void aFurnaceIsNotPutOnTheCraftingTable() throws Exception {
        MenuRig r = new MenuRig().give(0, st(Items.FURNACE, 1));
        r.block(r.feet.east(1), Blocks.CRAFTING_TABLE);
        BlockPos spot = run(r, Map.of()).placeSpot(r.mc, false);
        assertNotNull(spot);
        GatherRun.useOn(r.mc, spot.below(), net.minecraft.core.Direction.UP);
        r.serverTick();
        assertTrue(r.level.getBlockState(spot).is(Blocks.FURNACE), "at " + spot.subtract(r.feet) + " is " + r.level.getBlockState(spot).getBlock() + ", open: " + r.server.containerMenu.getClass().getSimpleName());
    }

    @Test
    void aFailedCraftLeavesNoTableOpen() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.OAK_LOG, 2));
        GatherRun g = run(r, Map.of());
        String end = craftAt(r, g, craft("oak_door", 1));
        assertTrue(end.startsWith("short of"), end);
        r.serverTick();
        run(r, action(g, craft("oak_planks", 1), false), 200);
        assertEquals(4, r.has(Items.OAK_PLANKS), "clicks lost: " + r.lostClicks);
        assertTrue(r.client.containerMenu instanceof InventoryMenu);
    }

    /** What a furnace holds that this run put down itself comes out first. */
    @Test
    void whatWasInTheFurnaceComesOutFirst() throws Exception {
        assertEquals("ok, bag 8 5 7 3, furnace 0 0 0", filledFurnace(true));
    }

    /** A furnace somebody else put down and filled: nothing is taken out of it and nothing put in. */
    @Test
    void somebodyElsesFilledFurnaceIsLeftAlone() throws Exception {
        String r = filledFurnace(false);
        assertTrue(r.contains("is in use: left alone") && r.endsWith("bag 0 0 0 0, furnace 5 7 3"), r);
    }

    private static String filledFurnace(boolean own) throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.COBBLESTONE, 8)).give(4, st(Items.COAL, 1));
        BlockPos f = r.feet.east(2);
        r.block(f, Blocks.FURNACE);
        var c = (net.minecraft.world.Container) r.level.getBlockEntity(f);
        c.setItem(0, st(Items.DIRT, 5));   // (does not smelt: nothing burns before the contents are read)
        c.setItem(1, st(Items.OAK_PLANKS, 7));
        c.setItem(2, st(Items.GLASS, 3));
        r.open(f);
        GatherRun g = run(r, Map.of());
        if (own) g.placedStations.add(f);
        Object a = action(g, smelt("stone", 8, "coal", 1), true);
        TestClient.set(a, "pos", f);
        String end = run(r, a, 3000);
        return end + ", bag " + r.has(Items.STONE) + " " + r.has(Items.DIRT) + " " + r.has(Items.OAK_PLANKS) + " " + r.has(Items.GLASS)
            + ", furnace " + c.getItem(0).getCount() + " " + c.getItem(1).getCount() + " " + c.getItem(2).getCount();
    }

    @Test
    void aHundredCraftsAreAStacksWorth() throws Exception {
        MenuRig r = new MenuRig().give(3, st(Items.OAK_LOG, 64)).give(4, st(Items.OAK_LOG, 36));
        assertEquals("ok", run(r, action(run(r, Map.of()), craft("oak_planks", 100), false), 200));
        assertEquals("256 36", r.has(Items.OAK_PLANKS) + " " + r.has(Items.OAK_LOG));
    }

}
