package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

/** The harness ends a run whose rounds stand still for 300 s: three fights with 9, 9 and 6 of 10 rods and full health were cut off so. */
class FightCountsAsProgressTest {
    private static Object field(Object o, String name) throws Exception { var f = o.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(o); }

    private static void set(Object o, String name, Object v) throws Exception { var f = o.getClass().getDeclaredField(name); f.setAccessible(true); f.set(o, v); }

    @Test void rodsAndBlazesHitAreRounds() throws Exception {
        var c = NetherRun.class.getDeclaredConstructors()[0];
        c.setAccessible(true);
        NetherRun r = (NetherRun) c.newInstance(NetherRun.Mode.BLAZES);
        BlazeRun b = new BlazeRun(10, s -> { });
        set(r, "blazes", b);
        int before = (int) r.describe().get("rounds");
        @SuppressWarnings("unchecked") Set<Integer> hit = (Set<Integer>) field(b, "hit");
        hit.add(7);
        int one = (int) r.describe().get("rounds");
        assertTrue(one > before, "a blaze hit");
        set(b, "lastRods", 1);
        assertTrue((int) r.describe().get("rounds") > one, "a rod");
        assertEquals((int) r.describe().get("rounds"), Integer.parseInt(r.recState().split("\t")[2]), "the recording says the same");
    }
}
