package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Runs that gather leaves (-Dmcbc.shears=on): no leaves to be found, and the spare shears in the off hand. */
class ShearsRunTest {
    @BeforeEach
    void on() { System.setProperty("mcbc.shears", "on"); }

    @AfterEach
    void off() { System.clearProperty("mcbc.shears"); GatherRun.current = null; }

    /** The game's natural sources and one recipe: a way to shears, without which the planner gives leaves up at once. */
    private static GameFacts facts() throws ReflectiveOperationException {
        var k = GameFacts.class.getDeclaredConstructors()[0];
        k.setAccessible(true);
        return (GameFacts) k.newInstance(new mcb.gather.Planner(java.util.List.of(
            mcb.gather.Recipe.craft("shears", true, "shears", 1, java.util.List.of(java.util.List.of("dirt"), java.util.List.of("dirt")))), mcb.gather.Sources.sources(Map.of()), Map.of()));
    }

    private static GatherRun run(Client c) throws ReflectiveOperationException {
        // (no drops lie about: the step looks for them)
        Client.set(net.minecraft.client.multiplayer.ClientLevel.class, "entityStorage", c.level,
            new net.minecraft.world.level.entity.TransientEntitySectionManager<>(net.minecraft.world.entity.Entity.class, null));
        return c.run(new BlockPos(0, 64, 0), Map.of("oak_leaves", 4), null, facts());
    }

    @Test
    void leavesThatAreNowhereAreLeftOutAndTheRunGoesOn() throws ReflectiveOperationException {
        Client c = new Client();
        c.player().getInventory().setItem(0, new ItemStack(Items.SHEARS));
        GatherRun r = run(c);
        for (int i = 0; i < 20000 && GatherRun.current == r && !"walking back to the build".equals(r.phase); i++) GatherRun.tick(c.mc);
        assertEquals("walking back to the build", r.phase, r.endText + " " + r.log);
        assertEquals(Map.of(Items.OAK_LEAVES, 4), r.gaps.items());
        assertTrue(r.log.stream().anyMatch(l -> l.contains("left out of the build")), r.log.toString());
    }

    @Test
    void theSpareShearsInTheOffHandComeToTheHotbarWhenTheFirstPairBreaks() throws ReflectiveOperationException {
        Client c = new Client();
        var inv = c.player().getInventory();
        inv.setItem(0, new ItemStack(Items.SHEARS));
        c.player().setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHEARS));
        GatherRun r = run(c);
        GatherRun.tick(c.mc);
        GatherRun.tick(c.mc);
        inv.setItem(0, ItemStack.EMPTY);   // (it broke)
        for (int i = 0; i < 40; i++) GatherRun.tick(c.mc);
        boolean onHotbar = false;
        for (int i = 0; i < 9; i++) onHotbar |= inv.getItem(i).is(Items.SHEARS);
        assertTrue(onHotbar, "the spare is still in the off hand; " + r.log);
    }
}
