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

/** More than one load out of a base chest that stands near the build site also goes to the chest there. */
class NearSiteTest {
    @Test void aBaseChestNearTheSiteIsHauledToo() throws Exception {
        Client c = new Client();
        BlockPos home = new BlockPos(8, 64, 0), from = new BlockPos(2, 64, 0), site = new BlockPos(10, 64, 0);
        var src = c.chest(from); var dst = c.chest(site);
        for (int i = 0; i < 27; i++) src.setItem(i, new ItemStack(Items.STONE, 64));
        for (int i = 0; i < 26; i++) c.me.getInventory().setItem(35 - i, new ItemStack(Items.DIRT, 64));
        c.me.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));   // (a hand that can open)
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box a = new Storage.Box(from, null, "chest"), d = new Storage.Box(site, null, "chest");
        a.read = true; a.items.put(Items.STONE, 27 * 64);
        d.read = true; d.depot = true; d.supply = true;
        st.boxes.add(a); st.boxes.add(d);
        GatherBaritone.walk = p -> c.me.at(p.offset(-2, 0, 0));
        GatherRun r = c.run(home, Map.of("stone", 27 * 64), st, Client.facts());
        // (what tickRun does with a plan that takes from storage: haul, then play what it returns)
        var haul = GatherRun.class.getDeclaredMethod("haul", net.minecraft.client.Minecraft.class, mcb.gather.Plan.class);
        haul.setAccessible(true);
        for (int i = 0; i < 12 && src.countItem(Items.STONE) > 0; i++) {
            var plan = r.plan(c.mc);
            if (plan.done()) break;
            Object act = haul.invoke(r, c.mc, plan);
            if (act != null) c.play(act, 1000);
        }
        assertEquals(27 * 64, dst.countItem(Items.STONE) + GatherRun.count(c.me, Items.STONE), "in the base's chest still: " + src.countItem(Items.STONE) + "; " + r.log);
    }
}
