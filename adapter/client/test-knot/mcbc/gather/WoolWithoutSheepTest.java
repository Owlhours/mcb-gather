package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;
import mcbc.MenuRig;
import mcbc.TestServer;
import org.junit.jupiter.api.Test;

/** The sheep are given up: wool is not hunted for in mineshafts instead (four webs' string for one wool). */
class WoolWithoutSheepTest {
    @Test void noSheepNoWool() {
        TestServer.get();
        mcb.mc.BlockFacts.install();
        String[] why = new String[1];
        GameFacts f = GameFacts.read(new MenuRig().mc, why);
        var plan = f.planner.without("white_wool", "no more sheep found in 10 minutes").plan(Map.of("white_wool", 12), Map.of("white_wool", 2, "shears", 1), Set.of(), null);
        assertEquals("[]", plan.steps().toString());
        assertTrue(plan.cannot().containsKey("white_wool"), plan.cannot().toString());
    }
}
