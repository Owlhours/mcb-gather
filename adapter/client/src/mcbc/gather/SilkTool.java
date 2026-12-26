package mcbc.gather;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import mcb.gather.Sources;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Gathering wants what a block drops without silk touch (cobblestone, coal, raw iron, diamonds). With a silk touch pickaxe in the bag the
 * stone came out as stone, and the run gave the cobblestone up after 3 minutes, even with a plain stone pickaxe beside it (seen, scene
 * silk-pickaxe). So such a tool is left in the bag for a block it would spoil when anything else will do, and the planner makes a plain
 * pickaxe when there is none. Only while a gathering run is on; {@code -Dmcbc.silkTool=off}: as before.
 */
public final class SilkTool {
    static final boolean ON = !"off".equalsIgnoreCase(System.getProperty("mcbc.silkTool", "on"));

    private SilkTool() { }

    static boolean silk(ItemStack s) {
        if (s.isEmpty() || !s.isEnchanted()) return false;
        for (var e : s.getEnchantments().keySet()) if (e.is(Enchantments.SILK_TOUCH)) return true;
        return false;
    }

    /** {@code tool} would bring the wrong drop of the block, and something else carried (or the hand, where that will do) brings the right one. */
    static boolean spoils(Inventory inv, ItemStack tool, BlockState s) {
        if (!ON || !silk(tool) || !mcb.mc.BlockFacts.silkOnly(BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath())) return false;
        if (!s.requiresCorrectToolForDrops()) return true;
        for (int i = 0; i < 36; i++) {
            ItemStack o = inv.getItem(i);
            if (!o.isEmpty() && o.isCorrectToolForDrops(s) && !silk(o)) return true;
        }
        return false;   // (the only one that breaks it at all: the way through still wants it)
    }

    /** For Baritone's choice of a tool: as {@link #spoils}, while a gathering run is on. */
    public static boolean spoilsNow(ItemStack tool, BlockState s) {
        if (!ON || GatherRun.current == null || !silk(tool)) return false;
        LocalPlayer p = Minecraft.getInstance().player;
        return p != null && spoils(p.getInventory(), tool, s);
    }

    /** What is carried, with the silk touch pickaxes counted apart ({@link Sources#silkApart}). */
    static Map<String, Integer> apart(LocalPlayer p, Map<String, Integer> have, Set<String> goal) {
        if (!ON) return have;
        Map<String, Integer> silk = new HashMap<>();
        Inventory inv = p.getInventory();
        for (int i = 0; i < 36; i++) if (silk(inv.getItem(i))) silk.merge(GameFacts.id(inv.getItem(i).getItem()), inv.getItem(i).getCount(), Integer::sum);
        return Sources.silkApart(have, silk, goal);
    }
}
