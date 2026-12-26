package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.Test;

/** The mod started with gathering in it: see {@link EntrypointTest}. */
class GatherEntrypointTest {
    /** Whether Tactical View is in this mod. */
    private static boolean tactical() {
        try { return Class.forName("mcbc.tactical.TacticalMod", false, GatherEntrypointTest.class.getClassLoader()) != null; } catch (ClassNotFoundException e) { return false; }
    }

    @Test void itsCommandsAreInTheBuilders() {
        var names = EntrypointTest.names();
        assertTrue(names.containsAll(EntrypointTest.BUILDER) && names.containsAll(java.util.List.of("gather", "nether", "base", "farm", "seed")), names.toString());
        assertEquals(EntrypointTest.BUILDER.size() + 5, names.size(), names.toString());
        TestCommands c = EntrypointTest.start();
        assertEquals(0, c.run("mcbc gather nosuchfile"));
        assertTrue(c.refused.removeLast().startsWith("[MCB] no schematic nosuchfile in "));
        assertEquals(1, c.run("mcbc seed off"));
        assertEquals("[MCB] the seed map is off: gathering searches with Baritone only", c.said.removeLast());
        mcbc.gather.SeedMap.enabled = true;
    }

    @Test void theHooksAreFilledOnce() {
        EntrypointTest.start();
        assertEquals("4 1 1 1", Hooks.TICK.size() + " " + Hooks.EVENTS.size() + " " + Hooks.CONFIG_LOADED.size() + " " + Hooks.HOLDERS.size());
        assertEquals(tactical() && EntrypointTest.left == 0 ? 1 : 0, Hooks.OTHERS.size());
        assertNull(Hooks.other());
        assertFalse(GameTime.byTicks.test(Minecraft.getInstance()));   // (no step clock in this JVM)
    }

    /** An area job of Tactical View keeps a run from starting. */
    @Test void anAreaJobIsAskedAbout() throws Exception {
        EntrypointTest.start();
        assumeTrue(tactical() && EntrypointTest.left == 0);
        Class<?> c = Class.forName("mcbc.tactical.AreaJobRunner");
        Object runner = c.getField("INSTANCE").get(null);
        var id = c.getDeclaredField("current");
        TestClient.set(c, runner, "current", TestClient.blank(id.getType()));
        try { assertEquals("an area job is running: pause or cancel it first", Hooks.other()); } finally { TestClient.set(c, runner, "current", null); }
    }

    /** Its two settings stand in the builder's file, are read again by /mcbc reload and written by /mcbc base. */
    @Test void itsSettingsStayInTheBuildersFile() throws Exception {
        TestCommands c = EntrypointTest.start();
        assertEquals("48 24 off", EntrypointTest.settings().getProperty("baseRadius") + " " + EntrypointTest.settings().getProperty("baseMargin") + " " + EntrypointTest.settings().getProperty("record"));
        assertEquals(19, EntrypointTest.settings().size());
        assertEquals(1, c.run("mcbc base 30"));
        assertEquals("[MCB] gathering looks in your supply containers within 30 blocks", c.said.removeLast());
        assertEquals("30 24", EntrypointTest.settings().getProperty("baseRadius") + " " + EntrypointTest.settings().getProperty("baseMargin"));
        Path file = FabricLoader.getInstance().getConfigDir().resolve("mcb-client.properties");
        Files.writeString(file, "baseRadius=12\nbaseMargin=1\nhostileRadius=17\n");
        assertEquals(1, c.run("mcbc reload"));
        assertEquals("12 4", GatherConfig.baseRadius + " " + GatherConfig.baseMargin);
        assertEquals("12 4 17.0", EntrypointTest.settings().getProperty("baseRadius") + " " + EntrypointTest.settings().getProperty("baseMargin") + " " + EntrypointTest.settings().getProperty("hostileRadius"));
        assertEquals(19, EntrypointTest.settings().size());
        assertNotNull(EntrypointTest.settings().getProperty("autoFill"));
    }
}
