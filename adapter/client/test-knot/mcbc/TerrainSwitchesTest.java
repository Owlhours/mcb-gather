package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import mcb.bot.Builder;
import mcbc.gather.TerrainSwitches;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.junit.jupiter.api.Test;

/** {@link TerrainSwitches}: a gathered build's planner may use its three switches, a player's own may not. */
class TerrainSwitchesTest {
    @Test void aGatheredBuildMayUseThem() throws Exception {
        TestServer.get();
        Builder b = planner();
        GatherBridge.setup(Set.of(), 0).builder().accept(b);
        assertFalse(b.clearTrapHere || b.stairsFirstHere || b.crouchHere, "not without its entrypoint");
        try {
            // (started as the game starts it: by its entry in fabric.mod.json)
            var mine = FabricLoader.getInstance().getEntrypointContainers("client", ClientModInitializer.class).stream().filter(e -> e.getDefinition().equals(TerrainSwitches.class.getName())).toList();
            assertEquals(1, mine.size());
            mine.getFirst().getEntrypoint().onInitializeClient();
            GatherBridge.setup(Set.of(), 0).builder().accept(b);
            assertTrue(b.clearTrapHere && b.stairsFirstHere && b.crouchHere);
        } finally { GatherBridge.BUILDER.clear(); }
        Builder player = planner();
        BuildSetup.PLAYER.builder().accept(player);
        assertFalse(player.clearTrapHere || player.stairsFirstHere || player.crouchHere);
    }

    private static Builder planner() {
        Builder b = TestClient.blank(Builder.class);
        TestClient.set(b, "keep", new HashSet<Integer>());
        return b;
    }
}
