package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import mcb.bot.Builder;
import mcb.schem.Schem;
import mcbc.gather.AimFree;
import mcbc.gather.GatherRun;
import mcbc.record.Recorder;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The builder's hooks with gathering in them ({@link GatherMod#hooks}): what the player and the builder do reaches the run. */
class GatherHooksTest {
    private static final BlockPos AT = new BlockPos(8, 80, 8);
    private Minecraft mc;

    @BeforeEach void world() {
        clear();
        mc = TestWorld.fresh(AT);
        mcb.mc.BlockFacts.install();
        mcb.build.StateInfo.init();
        GatherMod.hooks();
    }

    @AfterEach void clear() {
        for (List<?> l : List.of(Hooks.TICK, Hooks.EVENTS, Hooks.CONFIG_LOADED, Hooks.MOUSE, Hooks.HOLDERS, Hooks.OTHERS)) l.clear();
        GameTime.byTicks = m -> false;
        GatherRun.current = null; GatherRun.last = null;
        AimFree.digTarget = null;
        Driver.job = null; Driver.last = null; Driver.preview = null; Driver.supplies.clear(); McbcMod.pauseKey = null;
    }

    private static Schem glass() { return new Schem(1, 1, 1, new char[] {(char) Block.getId(Blocks.GLASS.defaultBlockState())}); }

    /** A run that is going on. */
    private GatherRun run() {
        GatherRun r = (GatherRun) TestWorld.make("mcbc.gather.GatherRun", "test", glass(), AT.offset(3, 0, 3), AT, new LinkedHashMap<String, Integer>(), new LinkedHashMap<String, String>(), null, null);
        TestClient.set(r, "state", GatherRun.State.RUNNING);
        return GatherRun.current = r;
    }

    @Test void theCommandsReachTheRun() {
        GatherRun r = run();
        TestCommands c = TestCommands.builder(mc);
        assertEquals(1, c.run("mcbc pause"));
        assertEquals(GatherRun.State.PAUSED, r.state());
        assertEquals("/mcbc pause", TestClient.get(r, "pauseReason"));
        assertEquals(1, c.run("mcbc resume"));
        assertEquals(GatherRun.State.RUNNING, r.state());
        assertEquals(1, c.run("mcbc stop"));
        assertEquals(GatherRun.State.DONE, r.state());
        assertEquals(List.of(), c.refused);
    }

    @Test void thePauseKeyReachesTheRun() {
        GatherRun r = run();
        McbcMod.pauseKey = new KeyMapping("test.pause", InputConstants.UNKNOWN.getValue(), KeyMapping.Category.MISC);
        TestClient.set(McbcMod.pauseKey, "clickCount", 1);
        McbcMod.pollKey();
        assertEquals(GatherRun.State.PAUSED, r.state());
        TestClient.set(McbcMod.pauseKey, "clickCount", 1);
        McbcMod.pollKey();
        assertEquals(GatherRun.State.RUNNING, r.state());
    }

    @Test void theTickReachesTheRun() {
        GatherRun r = run();
        TestClient.set(r, "state", GatherRun.State.BUILDING);   // (no build is there: over)
        Driver.preTick(mc);
        assertEquals(GatherRun.State.DONE, r.state());
    }

    /** The run is asked before the recorder writes down the tick. */
    @Test void theRunTicksBeforeTheRecorder() {
        GatherRun r = run();
        TestClient.set(r, "state", GatherRun.State.BUILDING);
        TestClient.set(Recorder.class, null, "lastGather", null);
        TestClient.set(Recorder.class, null, "active", true);
        try {
            Driver.preTick(mc);
            assertTrue(String.valueOf(field(Recorder.class, "lastGather")).startsWith("DONE"), String.valueOf(field(Recorder.class, "lastGather")));
        } finally { TestClient.set(Recorder.class, null, "active", false); }
    }

    @Test void theLogReachesTheRecorder() throws Exception {
        var file = java.nio.file.Files.createTempFile("mcbc", ".rec");
        TestClient.set(Recorder.class, null, "out", java.nio.file.Files.newBufferedWriter(file));
        TestClient.set(Recorder.class, null, "active", true);
        try { McbcMod.event("a line"); } finally { Recorder.stop("test"); TestClient.set(Recorder.class, null, "active", false); }
        String all = file.getFileName().toString().endsWith(".rec") ? java.nio.file.Files.readString(file) : "";
        assertTrue(all.contains("\tmcbc\ta line"), all);
    }

    @Test void noBuildStartsBesideARun() throws Exception {
        run();
        assertEquals("gathering for a build is running", Hooks.busy());
        var m = McbcMod.class.getDeclaredMethod("start", com.mojang.brigadier.context.CommandContext.class, String.class, Schem.class, BlockPos.class, boolean.class);
        assertEquals(5, m.getParameterCount());   // (what /mcbc build and preview end in: HooksTest runs the command)
        TestClient.set(GatherRun.current, "state", GatherRun.State.BUILDING);
        assertNull(Hooks.busy());
    }

    /** /mcbc gather while something else moves the player (an area job). */
    @Test void noRunStartsBesideOthers() {
        TestCommands c = new TestCommands(mc);
        GatherMod.register(c.dispatcher);
        Hooks.OTHERS.add(() -> "an area job is running: pause or cancel it first");
        c.dispatcher.register(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("try").executes(x -> GatherBridge.command(x, "t", glass(), AT.offset(3, 0, 3))));
        assertEquals(0, c.run("try"));
        assertEquals(List.of("[MCB] an area job is running: pause or cancel it first"), c.refused);
    }

    // ---- BuildSetup

    /** What a gathered build asks for: as it was before it had a class of its own. */
    @Test void aGatheredBuildIsStartedWithItsSetup() {
        int bread = net.minecraft.world.item.Item.getId(Items.BREAD);
        assertNull(GatherBridge.startBuild(mc, "t", glass(), AT.offset(3, 0, 3), Set.of(bread), 7, new GatherBridge.Gaps()));
        BuildSetup s = Driver.job.setup;
        Driver.job.stop("test");
        assertEquals("7 false false 5 true true true true true", s.tempLeast() + " " + s.scaffolding() + " " + s.autoFill() + " " + s.clearPasses() + " " + s.strict() + " " + s.toolWork() + " " + s.grassDirt() + " " + s.unwatched() + " " + s.ringPlants());
        Builder b = TestClient.blank(Builder.class);
        TestClient.set(b, "keep", new java.util.HashSet<Integer>());
        s.builder().accept(b);
        assertEquals(Set.of(bread), b.keep);
        assertTrue(b.strictSections && b.leftClearHere && b.grassDirtHere);
    }

    /** What is hung in beside it gets the same planner, after gathering's own. */
    @Test void othersSetUpTheGatheredBuildersToo() {
        List<Builder> seen = new ArrayList<>();
        java.util.function.Consumer<Builder> c = b -> { assertTrue(b.strictSections); seen.add(b); };
        GatherBridge.BUILDER.add(c);
        try {
            Builder b = TestClient.blank(Builder.class);
            TestClient.set(b, "keep", new java.util.HashSet<Integer>());
            GatherBridge.setup(Set.of(), 0).builder().accept(b);
            assertEquals(List.of(b), seen);
        } finally { GatherBridge.BUILDER.remove(c); }
    }

    private static Object field(Class<?> c, String name) {
        try { var f = c.getDeclaredField(name); f.setAccessible(true); return f.get(null); } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }
}
