package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcbc.TestClient;
import net.minecraft.client.MouseHandler;
import org.junit.jupiter.api.Test;

/** The game's own mouse turn of the player is counted as the player's (TacticalMouseMixin, applied here as in the game). */
class MouseLookTest {
    private static void turn(double dx) throws Exception {
        MouseHandler mouse = TestClient.blank(MouseHandler.class);
        TestClient.set(mouse, "accumulatedDX", dx);
        var m = MouseHandler.class.getDeclaredMethod("turnPlayer", double.class);
        m.setAccessible(true);
        // (what follows the count wants a whole client, natives and all: it fails)
        try { m.invoke(mouse, 0.05); } catch (java.lang.reflect.InvocationTargetException e) { /* nothing */ }
    }

    private static int moves() throws Exception {
        var f = GatherRun.class.getDeclaredField("mouseMoves");
        f.setAccessible(true);
        return f.getInt(null);
    }

    @Test void onlyAMovedMouseCounts() throws Exception {
        mcbc.Hooks.MOUSE.add(GatherRun::ownerMouse);   // (as GatherMod does)
        int before = moves();
        turn(0);
        assertEquals(before, moves());
        turn(7);
        assertEquals(before + 1, moves());
    }
}
