package mcbc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import mcb.bot.Builder;
import mcb.bot.Filler;
import mcb.bot.Grid;
import mcb.bot.Rules;
import mcb.build.Fill;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import mcb.schem.Schem;
import net.minecraft.client.gui.Gui;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The filling with the client mod's own body (LocalClient, the real builder) and the vanilla menus on both sides: what a click does is
 * the game's, on the client and on the server. The player stands beside everything; it does not walk here (mcb.headless.FillCheck does).
 */
class FillMenusTest {
    @AfterEach void end() { LocalClient.sentRotation = null; LocalClient.pendingPredictions = null; LocalClient.contentsArrived = -1; }

    MenuRig rig;
    Fill fill;
    String not;
    /** What the server's world does every tick. */
    Runnable live = () -> { };
    int ticks;

    /** The build's corner is at (1, 0, 1) from the player's feet; its blocks are put there, empty. {@code supply}: a chest at (-1, 0, 0), or null. */
    private void run(Schem s, ItemStack... supply) throws Exception {
        BlockPos o = rig.feet.offset(1, 0, 1), chest = rig.feet.offset(-1, 0, 0);
        for (int y = 0; y < s.sy; y++) for (int z = 0; z < s.sz; z++) for (int x = 0; x < s.sx; x++) rig.level.setBlock(o.offset(x, y, z), Block.stateById(s.get(x, y, z)), 2);
        TestClient.set(rig.mc, "gui", TestClient.blank(Gui.class));
        LocalClient.sentRotation = p -> new float[] {p.getYRot(), p.getXRot()};
        LocalClient.pendingPredictions = l -> 0;
        Target t = new Target(s);
        Site site = new Site(t, o.getX(), o.getY(), o.getZ(), Map.of());
        if (supply.length > 0) {
            rig.block(chest, Blocks.CHEST);
            for (int i = 0; i < supply.length; i++) ((Container) rig.level.getBlockEntity(chest)).setItem(i, supply[i]);
        }
        for (int i = 0; i < Math.max(1, supply.length); i++) {
            Site.Stock st = supply.length == 0 ? new Site.Stock(mcb.build.ItemInfo.AIR, 0, rig.feet.getX(), rig.feet.getY(), rig.feet.getZ(), 0)
                : new Site.Stock(mcb.mc.BlockFacts.itemId(supply[i].getItem()), supply[i].getCount(), chest.getX(), chest.getY(), chest.getZ(), i);
            st.ax = rig.feet.getX(); st.ay = rig.feet.getY(); st.az = rig.feet.getZ();
            site.stock.add(st);
        }
        LocalClient c = new LocalClient(rig.mc);
        Grid g = new Grid(o.getX(), o.getY(), o.getZ(), s.sx, s.sy, s.sz, t.ids, rig.feet.getX() - 4, rig.feet.getZ() - 4, 9, 9, 6, StateInfo.defaultState("stone"), false);
        g.outside = (x, y, z) -> 0;
        for (int y = 0; y < 6; y++) for (int z = 0; z < 9; z++) for (int x = 0; x < 9; x++) {
            BlockPos p = new BlockPos(g.x0 + x, g.y0 + y, g.z0 + z);
            int id = Block.getId(rig.level.getBlockState(p));
            g.cur[g.idx(p.getX(), p.getY(), p.getZ())] = (char) (StateInfo.air[id] ? 0 : id);
        }
        fill = new Fill(s, t);
        Throwable[] failed = {null};
        boolean[] over = {false};
        Thread bot = new Thread(() -> {
            try {
                c.awaitFirstTurn();
                Builder b = new Builder(c, g, site, new ClientOracle(c), Rules.client(56));
                b.maxTicks = Long.MAX_VALUE;
                new Filler(b, fill, site, m -> { }).run();
            } catch (Throwable e) { failed[0] = e; }
            over[0] = true;
            c.finish();
        });
        bot.setDaemon(true);
        bot.start();
        // (Job.mainTick and Job.apply, less the walking)
        while (true) {
            c.giveTurn();
            assertTrue(c.awaitTurn(60_000), "the bot thinks for a minute");
            if (over[0]) break;
            assertTrue(ticks++ < 5000, "it does not end");
            LocalClient.Frame f = c.frame;
            var p = rig.client;
            if (f.slot >= 0) p.getInventory().setSelectedSlot(f.slot);
            boolean screen = p.containerMenu != p.inventoryMenu;
            if (f.closeScreen) { if (screen) p.closeContainer(); }
            else if (f.slotClick != null && screen) rig.mc.gameMode.handleContainerInput(p.containerMenu.containerId, f.slotClick[0], f.slotClick[1], ContainerInput.values()[f.slotClick[2]], p);
            if (f.useClick && !screen) { c.usedThisTick = true; rig.mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, f.forced); }
            live.run();
            rig.serverTick();
            LocalClient.contentsArrived = p.containerMenu.containerId;
        }
        if (failed[0] != null) throw new AssertionError(failed[0]);
        not = fill.gaps(Job::itemName, i -> null).text();
    }

    private List<String> in(int x, int y, int z) {
        Container c = (Container) rig.level.getBlockEntity(rig.feet.offset(1 + x, y, 1 + z));
        List<String> l = new ArrayList<>();
        for (int i = 0; i < c.getContainerSize(); i++) if (!c.getItem(i).isEmpty()) l.add(i + ":" + c.getItem(i));
        return l;
    }
    private static ItemStack named(Item it, int n) {
        ItemStack s = new ItemStack(it, n);
        s.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("mine"));
        return s;
    }

    @Test void theItemsLieInTheServersDispenserAndHopper() throws Exception {
        rig = new MenuRig();
        // (from the hotbar and from the main inventory: their slots in a menu are the other way round)
        rig.give(0, new ItemStack(Items.ARROW, 40)).give(9, new ItemStack(Items.ARROW, 40)).give(35, new ItemStack(Items.WATER_BUCKET)).give(8, new ItemStack(Items.GOLD_INGOT, 64)).give(17, new ItemStack(Items.OAK_BUTTON, 5));
        rig.give(1, named(Items.ARROW, 9));
        run(new Filled(3, 1, 1).put(0, 0, 0, Blocks.DISPENSER.defaultBlockState(), Filled.item(0, "arrow", 64), Filled.item(5, "arrow", 7), Filled.item(8, "water_bucket", 1))
            .put(1, 0, 0, Blocks.HOPPER.defaultBlockState(), Filled.item(0, "gold_ingot", 41), Filled.named(Filled.item(1, "stick", 1)), Filled.named(Filled.item(2, "stick", 1)), Filled.named(Filled.item(3, "stick", 1)), Filled.named(Filled.item(4, "stick", 1)))
            .put(2, 0, 0, Blocks.COMPARATOR.defaultBlockState().setValue(net.minecraft.world.level.block.ComparatorBlock.FACING, Direction.WEST)).schem());
        assertNull(not);
        assertEquals(List.of("0:64 minecraft:arrow", "5:7 minecraft:arrow", "8:1 minecraft:water_bucket"), in(0, 0, 0));
        assertEquals(List.of("0:41 minecraft:gold_ingot", "1:1 minecraft:oak_button", "2:1 minecraft:oak_button", "3:1 minecraft:oak_button", "4:1 minecraft:oak_button"), in(1, 0, 0));
        assertEquals(9 + 9, rig.has(Items.ARROW), "the player's named ones stay");
        assertEquals(9, rig.server.getInventory().getItem(1).getCount());
        assertEquals(23, rig.has(Items.GOLD_INGOT));
        assertTrue(rig.server.containerMenu == rig.server.inventoryMenu && rig.lostClicks == 0, "shut, and no click for another screen");
    }

    /** From a supply chest, exact numbers; the chest gets nothing. */
    @Test void fetchedFromTheChest() throws Exception {
        rig = new MenuRig();
        rig.give(0, new ItemStack(Items.DIRT, 5));
        run(new Filled(1, 1, 1).put(0, 0, 0, Blocks.DROPPER.defaultBlockState(), Filled.item(2, "cobblestone", 40)).schem(), named(Items.COBBLESTONE, 64), new ItemStack(Items.COBBLESTONE, 64));
        assertEquals(List.of("2:40 minecraft:cobblestone"), in(0, 0, 0));
        Container chest = (Container) rig.level.getBlockEntity(rig.feet.offset(-1, 0, 0));
        int n = 0;
        for (int i = 0; i < 27; i++) n += chest.getItem(i).getCount();
        assertEquals(128 - 40, n);
        assertEquals(0, chest.countItem(Items.DIRT));
        assertEquals(64, chest.getItem(0).getCount(), "the named one is not touched");
    }

    /** The server's own hopper code empties it into the chest below all the while. */
    @Test void aHopperThatPassesOnWhileItIsFilled() throws Exception {
        rig = new MenuRig();
        rig.give(0, new ItemStack(Items.REDSTONE, 64));
        BlockPos hopper = rig.feet.offset(1, 1, 1);
        live = () -> { if (rig.level.getBlockEntity(hopper) instanceof HopperBlockEntity h) HopperBlockEntity.pushItemsTick(rig.level, hopper, rig.level.getBlockState(hopper), h); };
        run(new Filled(2, 2, 1).put(0, 0, 0, Blocks.CHEST.defaultBlockState()).put(0, 1, 0, Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.DOWN), Filled.item(0, "redstone", 20), Filled.item(1, "redstone", 3))
            .put(1, 1, 0, Blocks.COMPARATOR.defaultBlockState().setValue(net.minecraft.world.level.block.ComparatorBlock.FACING, Direction.WEST)).schem());
        assertNull(not);
        assertEquals(64 - 23, rig.has(Items.REDSTONE), "23 went in, wherever they are by now");
        assertTrue(((Container) rig.level.getBlockEntity(rig.feet.offset(1, 0, 1))).countItem(Items.REDSTONE) > 0, "some have moved on");
    }

    @Test void aMinecartOnTheServersRail() throws Exception {
        rig = new MenuRig();
        rig.give(4, new ItemStack(Items.HOPPER_MINECART));
        run(new Filled(1, 1, 1).put(0, 0, 0, Blocks.RAIL.defaultBlockState()).cart(0, 0, 0, "hopper_minecart").schem());
        assertNull(not);
        assertEquals(0, rig.has(Items.HOPPER_MINECART));
        // (the server takes the item only after it has made the cart: MinecartItem.useOn; the cart itself is not seen in a level that does not tick)
        assertEquals("0 items put into 0 containers, 1 minecart put on its rail", fill.done());
    }
}
