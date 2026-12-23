package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class GatherRulesTest {
    /** A world of single cells: key "x,y,z" -> block; guarded cells and build-box cells by x range. */
    static GatherRules rules(Map<String, String> blocks, int guardedFromX, int buildFromX, Set<String> kinds) {
        return new GatherRules(new GatherRules.World() {
            public String block(int x, int y, int z) { return blocks.getOrDefault(x + "," + y + "," + z, "air"); }
            public boolean guarded(int x, int y, int z) { return x >= guardedFromX; }
            public boolean inBuild(int x, int y, int z) { return x >= buildFromX; }
        }, kinds);
    }

    @Test void naturalBlocksMayBeBroken() {
        GatherRules r = rules(Map.of("0,0,0", "stone", "1,0,0", "oak_log", "2,0,0", "iron_ore", "3,0,0", "oak_leaves", "4,0,0", "dirt", "5,0,0", "short_grass"), 100, 100, Set.of());
        for (int x = 0; x <= 5; x++) assertTrue(r.mayBreak(x, 0, 0), "x=" + x);
    }

    @Test void builtBlocksAndContainersMayNot() {
        GatherRules r = rules(Map.of("0,0,0", "oak_planks", "1,0,0", "chest", "2,0,0", "blue_shulker_box", "3,0,0", "furnace", "4,0,0", "glass", "5,0,0", "barrel"), 100, 100, Set.of());
        for (int x = 0; x <= 5; x++) assertFalse(r.mayBreak(x, 0, 0), "x=" + x);
        assertEquals("a container (chest)", r.why(1, 0, 0));
        assertEquals("not natural (oak_planks)", r.why(0, 0, 0));
    }

    @Test void theBaseGuardWins() {
        GatherRules r = rules(Map.of("0,0,0", "stone", "10,0,0", "stone"), 10, 100, Set.of());
        assertTrue(r.mayBreak(0, 0, 0));
        assertFalse(r.mayBreak(10, 0, 0));
        assertEquals("inside the base the guard protects", r.why(10, 0, 0));
    }

    @Test void theBuildItselfMayNotBeBroken() {
        // the schematic uses dirt: dirt in its box is the build, dirt outside it is ground
        GatherRules r = rules(Map.of("0,0,0", "dirt", "20,0,0", "dirt", "20,1,0", "stone"), 100, 20, Set.of("dirt"));
        assertTrue(r.mayBreak(0, 0, 0));
        assertFalse(r.mayBreak(20, 0, 0));
        assertTrue(r.mayBreak(20, 1, 0), "a kind the schematic does not use");
    }

    @Test void airAndBedrockAreNotBlocksToBreak() {
        GatherRules r = rules(Map.of("1,0,0", "bedrock"), 100, 100, Set.of());
        assertEquals("nothing there", r.why(0, 0, 0));
        assertFalse(r.mayBreak(1, 0, 0));
        assertNull(rules(Map.of("0,0,0", "sand"), 100, 100, Set.of()).why(0, 0, 0));
    }
}
