package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.gather.Recipe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** What a craft needs is hauled to the site's chest once, not again every round until the base has none. */
class ReHaulTest {
    @Test void onlyWhatThePlanTakesLeavesTheBase() throws Exception {
        Client c = new Client();
        BlockPos home = new BlockPos(100, 64, 0), from = new BlockPos(2, 64, 0), site = new BlockPos(102, 64, 0);
        var src = c.chest(from); var dst = c.chest(site);
        for (int i = 0; i < 8; i++) src.setItem(i, new ItemStack(Items.OAK_LOG, 64));
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box a = new Storage.Box(from, null, "chest"), d = new Storage.Box(site, null, "chest");
        a.read = true; a.items.put(Items.OAK_LOG, 512);
        d.read = true; d.depot = true; d.supply = true;
        st.boxes.add(a); st.boxes.add(d);
        GatherBaritone.walk = p -> c.me.at(p.offset(-2, 0, 0));
        Recipe planks = Recipe.craft("minecraft:oak_planks", true, "oak_planks", 4, List.of(List.of("oak_log")));
        GatherRun r = c.run(home, Map.of("oak_planks", 640), st, Client.facts(planks));   // 160 logs
        var haul = GatherRun.class.getDeclaredMethod("haul", net.minecraft.client.Minecraft.class, mcb.gather.Plan.class);
        haul.setAccessible(true);
        for (int i = 0; i < 6; i++) {
            var plan = r.plan(c.mc);
            if (plan.take().isEmpty()) break;   // (the logs are carried: crafting comes next)
            c.play(haul.invoke(r, c.mc, plan), 1000);
        }
        assertEquals(512 - 160, src.countItem(Items.OAK_LOG), r.log.toString());
        assertEquals(160, GatherRun.count(c.me, Items.OAK_LOG), r.log.toString());
    }

    /** The last few of the goal lie in a base chest near the site: they come from there, not back out of the site's chest. */
    @Test void theSitesChestIsNotEmptiedForTheGoal() throws Exception {
        Client c = new Client();
        BlockPos home = new BlockPos(8, 64, 0), from = new BlockPos(2, 64, 0), site = new BlockPos(10, 64, 0);
        var src = c.chest(from); var dst = c.chest(site);
        src.setItem(0, new ItemStack(Items.STONE, 10));
        for (int i = 0; i < 20; i++) dst.setItem(i, new ItemStack(Items.STONE, 64));
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box a = new Storage.Box(from, null, "chest"), d = new Storage.Box(site, null, "chest");
        a.read = true; a.items.put(Items.STONE, 10);
        d.read = true; d.depot = true; d.supply = true; d.items.put(Items.STONE, 1280);
        st.boxes.add(a); st.boxes.add(d);
        GatherBaritone.walk = p -> c.me.at(p.offset(-2, 0, 0));
        GatherRun r = c.run(home, Map.of("stone", 1290), st, Client.facts());
        var haul = GatherRun.class.getDeclaredMethod("haul", net.minecraft.client.Minecraft.class, mcb.gather.Plan.class);
        haul.setAccessible(true);
        c.play(haul.invoke(r, c.mc, r.plan(c.mc)), 1000);
        assertEquals(1280, dst.countItem(Items.STONE), r.log.toString());
        assertEquals(10, GatherRun.count(c.me, Items.STONE), r.log.toString());
        assertTrue(r.plan(c.mc).done());
    }
}
