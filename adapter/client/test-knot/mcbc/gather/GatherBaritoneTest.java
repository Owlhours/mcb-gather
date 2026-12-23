package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mcb.schem.Schem;
import mcbc.TestClient;
import mcbc.TestLevel;
import mcbc.TestServer;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Baritone's settings during a run, and what the player gets back when it pauses. */
class GatherBaritoneTest {
    Minecraft mc;
    Settings s;

    @BeforeAll
    static void server() { TestServer.get(); }

    @BeforeEach
    void client() {
        mc = TestClient.install(true);
        TestLevel.install(mc);
        FakeBaritone.install();
        s = BaritoneAPI.getSettings();
    }

    @AfterEach
    void down() { BaseGuard.clear(); }

    /** Common ores are looked for at the height of the last log (as in 0.9.10), also after a rarer ore was mined at its own. */
    @Test
    void commonOresKeepTheHeightTheyHadARarerOneHasItsOwn() {
        int user = s.legitMineYLevel.value;
        GatherBaritone.Saved saved = GatherBaritone.Saved.apply(List.of());
        try {
            GatherBaritone.mine(List.of(Blocks.OAK_LOG));
            assertEquals(64, s.legitMineYLevel.value, "logs: at the player's height");
            GatherBaritone.mine(List.of(Blocks.IRON_ORE));
            assertEquals(64, s.legitMineYLevel.value, "iron ore");
            GatherBaritone.mine(List.of(Blocks.GOLD_ORE));
            assertEquals(-16, s.legitMineYLevel.value, "gold ore");
            GatherBaritone.mine(List.of(Blocks.IRON_ORE));
            assertEquals(64, s.legitMineYLevel.value, "iron ore after gold");
        } finally { saved.restore(); }
        assertEquals(user, s.legitMineYLevel.value, "after the run");
    }

    GatherRun running() throws Exception {
        var c = GatherRun.class.getDeclaredConstructor(String.class, Schem.class, BlockPos.class, BlockPos.class, Map.class, Map.class, GameFacts.class, Storage.class);
        c.setAccessible(true);
        GatherRun r = c.newInstance("t", new Schem(1, 1, 1, new char[1]), BlockPos.ZERO, BlockPos.ZERO, new LinkedHashMap<>(), new LinkedHashMap<>(), null, null);
        TestClient.set(r, "saved", GatherBaritone.Saved.apply(List.of(Blocks.CHEST)));
        BaseGuard.set(new BaseGuard(0, 0, 20, 20, false, null, null));
        TestClient.set(mc, "player", null);   // (no chat)
        Options o = TestClient.blank(Options.class);
        KeyMapping none = TestClient.blank(KeyMapping.class);
        TestClient.set(none, "key", com.mojang.blaze3d.platform.InputConstants.UNKNOWN);
        for (String k : new String[] {"keyUp", "keyDown", "keyLeft", "keyRight", "keyJump", "keyShift", "keyAttack", "keyUse", "keyInventory"}) TestClient.set(o, k, none);
        TestClient.set(mc, "options", o);
        return r;
    }

    @Test
    void aPausedRunLetsThePlayerBreakBlocksInTheBase() throws Exception {
        GatherRun r = running();
        BlockPos p = new BlockPos(5, 64, 5);
        assertFalse(BaseGuard.allowsBreak(p));
        r.pause(mc, "you pressed forward");
        boolean paused = BaseGuard.allowsBreak(p);
        r.resume(mc);
        boolean resumed = BaseGuard.allowsBreak(p);
        r.fail(mc, "end");
        assertTrue(paused, "paused: the player's own break in the base");
        assertFalse(resumed, "resumed: the guard is up again");
        assertTrue(BaseGuard.allowsBreak(p), "ended");
    }

    /** (Baritone moves tools and scaffolding about in the hotbar on every tick while allowInventory is on, walking or not.) */
    @Test
    void aPausedRunGivesThePlayersBaritoneSettingsBack() throws Exception {
        assertFalse(s.allowInventory.value);
        var scaffold = List.copyOf(s.acceptableThrowawayItems.value);
        GatherRun r = running();
        GatherBaritone.throwaway(List.of(Items.DIRT));
        assertTrue(s.allowInventory.value);
        r.pause(mc, "you pressed forward");
        boolean inventory = s.allowInventory.value;
        var items = List.copyOf(s.acceptableThrowawayItems.value);
        r.resume(mc);
        boolean again = s.allowInventory.value;
        r.fail(mc, "end");
        assertFalse(inventory, "allowInventory while paused");
        assertEquals(scaffold, items, "scaffolding while paused");
        assertTrue(again, "resumed: the run's settings again");
        assertFalse(s.allowInventory.value, "after the run");
    }
}
