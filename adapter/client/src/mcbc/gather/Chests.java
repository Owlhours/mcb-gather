package mcbc.gather;

import java.util.HashMap;
import java.util.Map;
import mcbc.SupplyStock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The hands for containers: a face the player can see and reach, an empty hand to open with, and exact moves. */
public final class Chests {
    private Chests() { }

    static final double REACH = 4.3;

    /**
     * A click on the container at {@code pos} (or its other half) that the player could make from where it stands:
     * the face's point within reach and the first thing the look ray hits. Null if there is none (out of reach, or
     * walled in).
     */
    static BlockHitResult clickable(Minecraft mc, BlockPos pos, BlockPos other) {
        LocalPlayer p = mc.player;
        Vec3 eye = p.getEyePosition();
        BlockHitResult best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos t : other == null ? new BlockPos[] {pos} : new BlockPos[] {pos, other}) {
            for (Direction d : Direction.values()) {
                // a point just inside the block's shape on that side (a chest is a little smaller than its cell)
                Vec3 aim = Vec3.atCenterOf(t).add(d.getStepX() * 0.3, d.getStepY() * 0.3 - (d == Direction.UP ? 0.1 : 0), d.getStepZ() * 0.3);
                double dist = eye.distanceTo(aim);
                if (dist > REACH) continue;
                BlockHitResult hit = mc.level.clip(new ClipContext(eye, aim, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
                if (hit.getType() != HitResult.Type.BLOCK) continue;
                if (!hit.getBlockPos().equals(t)) continue;
                if (dist < bd) { bd = dist; best = hit; }
            }
        }
        return best;
    }

    /** Looks at the hit and uses it with the main hand (as a right click). */
    static void use(Minecraft mc, BlockHitResult hit) {
        LocalPlayer p = mc.player;
        Vec3 eye = p.getEyePosition(), at = hit.getLocation();
        double dx = at.x - eye.x, dy = at.y - eye.y, dz = at.z - eye.z;
        p.setYRot(Mth.wrapDegrees((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f));
        p.setXRot(Mth.clamp((float) (-(Mth.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * Mth.RAD_TO_DEG)), -90f, 90f));
        var result = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hit);
        if (result.consumesAction()) p.swing(InteractionHand.MAIN_HAND);
    }

    /**
     * Nothing that could be put down or poured in the main hand, so a right click on a container only opens it (a chest
     * that can't open would otherwise get the held block placed against it). True when the hand is safe now.
     */
    static boolean safeHand(Minecraft mc) {
        LocalPlayer p = mc.player;
        Inventory inv = p.getInventory();
        int i = mcb.gather.HaulLoad.hand(inv.getSelectedSlot(), p.containerMenu == p.inventoryMenu, k -> inv.getItem(k).isEmpty(), k -> safe(inv.getItem(k)));
        if (i < 0) return false;
        if (i < 9) {
            if (i != inv.getSelectedSlot()) inv.setSelectedSlot(i);
            return true;
        }
        mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, i, inv.getSelectedSlot(), ContainerInput.SWAP, p);
        return inv.getSelectedItem().isEmpty();
    }

    /**
     * Nothing at all in the main hand, if there is room for that: with both hands empty a block opens for a sneaking player
     * too. (Not {@link #safeHand}: a pickaxe is safe, but a sneaking click with one opens nothing.)
     */
    static void emptyHand(Minecraft mc) {
        LocalPlayer p = mc.player;
        Inventory inv = p.getInventory();
        int i = mcb.gather.HaulLoad.hand(inv.getSelectedSlot(), p.containerMenu == p.inventoryMenu, k -> inv.getItem(k).isEmpty(), k -> inv.getItem(k).isEmpty());
        if (i >= 9) mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, i, inv.getSelectedSlot(), ContainerInput.SWAP, p);
        else if (i >= 0 && i != inv.getSelectedSlot()) inv.setSelectedSlot(i);
    }

    private static boolean safe(ItemStack s) {
        if (s.isEmpty()) return true;
        Item i = s.getItem();
        if (i instanceof BlockItem || i instanceof BucketItem) return false;
        String id = GameFacts.id(i);
        return id.endsWith("_pickaxe") || id.endsWith("_sword") || id.equals("stick") || id.endsWith("_ingot") || id.equals("coal") || id.equals("charcoal")
            || id.endsWith("_nugget") || id.equals("diamond") || id.equals("emerald") || id.equals("raw_iron") || id.equals("raw_copper") || id.equals("raw_gold")
            || id.equals("clay_ball") || id.equals("flint") || id.equals("string") || id.equals("paper");
    }

    /** Whether the menu is a container's (a chest, barrel or shulker box), not the player's own. */
    static boolean isBoxMenu(AbstractContainerMenu m) {
        return m instanceof ChestMenu || m instanceof ShulkerBoxMenu;
    }

    /** How many slots of the open menu are the container's (they come first). */
    static int boxSlots(AbstractContainerMenu m) {
        return m.slots.size() - 36;
    }

    /** Whether the bot may take it: anything in a supply chest, those are entirely for the bot; of every chest there is
     *  ({@link Storage#takeAll}) only what is {@link SupplyStock#plain}. */
    public static boolean usable(ItemStack s) { return !Storage.takeAll() || SupplyStock.plain(s); }

    /** The container's contents that may be taken ({@link #usable}) as the open menu shows them. */
    static Map<Item, Integer> contents(AbstractContainerMenu m) {
        Map<Item, Integer> out = new HashMap<>();
        int n = boxSlots(m);
        for (int i = 0; i < n; i++) {
            ItemStack s = m.getSlot(i).getItem();
            if (!s.isEmpty() && usable(s)) out.merge(s.getItem(), s.getCount(), Integer::sum);
        }
        return out;
    }

    /** How many of {@code item} the slots [a, b) of the menu hold. */
    static int count(AbstractContainerMenu m, int a, int b, Item item) {
        int n = 0;
        for (int i = a; i < b; i++) { ItemStack s = m.getSlot(i).getItem(); if (s.is(item) && usable(s)) n += s.getCount(); }
        return n;
    }

    /** How many more of {@code item} fit in the slots [a, b) of the menu. */
    static int room(AbstractContainerMenu m, int a, int b, Item item) {
        int n = 0, max = item.getDefaultMaxStackSize();
        for (int i = a; i < b; i++) {
            ItemStack s = m.getSlot(i).getItem();
            if (s.isEmpty()) n += max;
            else if (s.is(item) && s.getComponents().isEmpty() == item.getDefaultInstance().getComponents().isEmpty()) n += Math.max(0, s.getMaxStackSize() - s.getCount());
        }
        return n;
    }

    /** How many more of {@code item} the player's own inventory takes (36 slots). */
    static int room(LocalPlayer p, Item item) {
        Inventory inv = p.getInventory();
        int n = 0, max = item.getDefaultMaxStackSize();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getItem(i);
            if (s.isEmpty()) n += max;
            else if (s.is(item)) n += Math.max(0, s.getMaxStackSize() - s.getCount());
        }
        return n;
    }

    /** Something on the hotbar to open a chest with ({@link #safe}; an empty slot does not count, a load fills it). */
    static boolean toolOnHotbar(LocalPlayer p) {
        for (int i = 0; i < 9; i++) { ItemStack s = p.getInventory().getItem(i); if (!s.isEmpty() && safe(s)) return true; }
        return false;
    }

    static int freeSlots(LocalPlayer p) {
        int n = 0;
        for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).isEmpty()) n++;
        return n;
    }

    /**
     * Moves exactly up to {@code k} of {@code item} from the menu's slots [fa, fb) to its slots [ta, tb): whole stacks by
     * shift-click where a whole stack is wanted, else one at a time with right clicks. Returns how many moved.
     */
    static int move(Minecraft mc, AbstractContainerMenu m, int fa, int fb, int ta, int tb, Item item, int k) {
        int moved = 0;
        // (a named one or a full shulker box only when the plain ones are used up)
        for (int j = fa; j < fb + (fb - fa) && moved < k; j++) {
            int i = j < fb ? j : j - (fb - fa);
            ItemStack s = m.getSlot(i).getItem();
            if (!s.is(item) || !usable(s) || j < fb && !SupplyStock.plain(s)) continue;
            int want = k - moved;
            if (s.getCount() <= want) {
                int before = count(m, ta, tb, item);
                click(mc, m, i, 0, ContainerInput.QUICK_MOVE);
                int got = count(m, ta, tb, item) - before;
                moved += got;
                if (got <= 0) break;   // no room
                continue;
            }
            // part of a stack: pick it up, drop one at a time where it fits, put the rest back
            click(mc, m, i, 0, ContainerInput.PICKUP);
            for (int guard = 0; moved < k && !m.getCarried().isEmpty() && guard < 128; guard++) {
                int dest = destFor(m, ta, tb, m.getCarried());
                if (dest < 0) break;
                click(mc, m, dest, 1, ContainerInput.PICKUP);
                moved++;
            }
            if (!m.getCarried().isEmpty()) click(mc, m, i, 0, ContainerInput.PICKUP);
            if (!m.getCarried().isEmpty()) {
                // the source slot took something else meanwhile: any empty slot on the source side
                for (int q = fa; q < fb && !m.getCarried().isEmpty(); q++) if (m.getSlot(q).getItem().isEmpty()) click(mc, m, q, 0, ContainerInput.PICKUP);
            }
            break;
        }
        return moved;
    }

    private static int destFor(AbstractContainerMenu m, int a, int b, ItemStack carried) {
        for (int i = a; i < b; i++) {
            ItemStack s = m.getSlot(i).getItem();
            if (!s.isEmpty() && ItemStack.isSameItemSameComponents(s, carried) && s.getCount() < s.getMaxStackSize()) return i;
        }
        for (int i = a; i < b; i++) if (m.getSlot(i).getItem().isEmpty()) return i;
        return -1;
    }

    static void click(Minecraft mc, AbstractContainerMenu menu, int slot, int button, ContainerInput type) {
        mc.gameMode.handleContainerInput(menu.containerId, slot, button, type, mc.player);
    }
}
