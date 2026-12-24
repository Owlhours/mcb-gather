package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;

import mcbc.TestClient;
import mcbc.TestWorld;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Home through the closed-in portal: in the world of {@link NetherGatherTest}, with its fake Baritone ({@link FakeBaritone}). */
class WayHomeTest {
    final NetherGatherTest w = new NetherGatherTest();

    @BeforeAll static void once() { NetherGatherTest.once(); }

    @BeforeEach void world() {
        w.world();
        // (a list of entities, empty: the look round the portal reads it)
        TestClient.set(w.mc.level, "entityStorage", new net.minecraft.world.level.entity.TransientEntitySectionManager<>(net.minecraft.world.entity.Entity.class,
            (net.minecraft.world.level.entity.LevelCallback<net.minecraft.world.entity.Entity>) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {net.minecraft.world.level.entity.LevelCallback.class}, (o, m, a) -> null)));
    }

    @AfterEach void down() { w.down(); }

    /** A run on its way home, in the pocket before the portal. */
    private NetherRun home(NetherRun.Mode mode, String phase) {
        NetherGatherTest.held(k -> false);
        NetherRun r = w.run = (NetherRun) TestWorld.make("mcbc.gather.NetherRun", mode);
        for (var e : java.util.Map.of("plan", NetherGatherTest.PLAN, "home", NetherGatherTest.PLAN, "stepSide", 1, "tunnelColumn", 1, "column", 1, "entries", 1, "phase", phase).entrySet()) TestClient.set(r, e.getKey(), e.getValue());
        TestClient.set(r, "saved", GatherBaritone.Saved.apply(java.util.List.of()));
        NetherRun.current = r;
        return r;
    }

    /**
     * A little too near, the body touches the portal, and it steps back first. After that it went on as after its arrival: the shell looked over, the
     * tunnel closed again and opened again, round and round (seen: 0 of 5 came home).
     */
    @Test void tooNearThePortalIsNoArrival() {
        for (var mode : new NetherRun.Mode[] {NetherRun.Mode.RETURN, NetherRun.Mode.GATHER}) {
            NetherRun r = home(mode, "securing");
            TestWorld.call(r, "openTunnel");
            TestWorld.call(r, "to", "entering");
            w.put(10.5, 80, 6.32);   // (the pocket's middle is 6.5, the portal's face 6.0)
            w.tick(1);
            assertEquals("stepping out", TestWorld.get(r, "phase"));
            w.put(10.5, 80, 6.5);
            w.tick(1);
            assertEquals("entering", TestWorld.get(r, "phase"), mode + " on its way home");
            r.stop(Minecraft.getInstance(), "next");
        }
    }

    /** After the arrival it is as before: the way out leads to the shell. */
    @Test void theArrivalLeadsToTheShell() {
        NetherRun r = home(NetherRun.Mode.RETURN, "clearing the way out");
        TestWorld.call(r, "to", "stepping out");
        w.put(10.5, 80, 6.5);
        w.tick(1);
        assertEquals("securing", TestWorld.get(r, "phase"));
    }
}
