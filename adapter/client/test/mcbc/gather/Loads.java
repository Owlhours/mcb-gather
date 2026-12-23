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

/** A base chest at 2 64 0 and the site's chest at 102 64 0, for the haul tests; a walk puts the player there at once. */
abstract class Loads {
    final Client c = new Client();
    final BlockPos home = new BlockPos(100, 64, 0), from = new BlockPos(2, 64, 0), site = new BlockPos(102, 64, 0);
    net.minecraft.world.SimpleContainer src, dst;

    Storage storage(int stacks) {
        src = c.chest(from); dst = c.chest(site);
        for (int i = 0; i < stacks && i < 27; i++) src.setItem(i, new ItemStack(Items.STONE, 64));
        Storage st = new Storage(new BlockPos(0, 64, 0), 32);
        Storage.Box a = new Storage.Box(from, null, "chest"), d = new Storage.Box(site, null, "chest");
        a.read = true; a.items.put(Items.STONE, stacks * 64);
        d.read = true; d.depot = true; d.supply = true;
        st.boxes.add(a); st.boxes.add(d);
        GatherBaritone.walk = p -> c.me.at(p.offset(p.equals(home) ? 0 : -2, 0, 0));
        return st;
    }

    void fill(int slots) { for (int i = 0; i < slots; i++) c.me.getInventory().setItem(35 - i, new ItemStack(Items.DIRT, 64)); }
}
