package mcbc;

import com.mojang.authlib.GameProfile;
import io.netty.channel.ChannelHandler;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientRecipeContainer;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A client player and its server player with real vanilla menus on both sides, and the traffic between them: a click
 * changes the client's menu at once and waits for {@link #serverTick()}, which runs it on the server's menu, ticks the
 * furnace and sends the server's contents back. The client's level shows the server's blocks. The player stands on a
 * stone floor of its own in the air.
 */
public final class MenuRig {
    public final Minecraft mc;
    public final ServerPlayer server;
    public final FakePlayer client;
    public final ServerLevel level = TestServer.level();
    /** The cell the player stands in (floor one below, 9 x 9, all else air). */
    public final BlockPos feet;
    private final ArrayDeque<Runnable> toServer = new ArrayDeque<>();
    public BlockPos furnace;
    /** Clicks for a menu that is not the open one: the game drops them (with a warning in its log). */
    public int lostClicks;

    private static int rigs;

    /** The client's player: what would need a window or a connection goes to the rig. */
    public static final class FakePlayer extends LocalPlayer {
        MenuRig rig;
        private FakePlayer() { super(null, null, null, null, null, null, false, null); }
        @Override public void closeContainer() {
            rig.toServer.add(() -> rig.server.doCloseContainer());
            containerMenu = inventoryMenu;
        }
        @Override public void swing(InteractionHand hand) { }
        @Override public void updateTutorialInventoryAction(ItemStack a, ItemStack b, net.minecraft.world.inventory.ClickAction c) { }
        @Override public boolean hasInfiniteMaterials() { return false; }
    }

    static final class FakeMode extends MultiPlayerGameMode {
        MenuRig rig;
        private FakeMode() { super(null, null); }
        @Override public void handleContainerInput(int id, int slot, int button, ContainerInput type, Player p) {
            if (id != p.containerMenu.containerId) { rig.lostClicks++; return; }
            p.containerMenu.clicked(slot, button, type, p);
            rig.toServer.add(() -> { if (rig.server.containerMenu.containerId == id) rig.server.containerMenu.clicked(slot, button, type, rig.server); });
        }
        @Override public InteractionResult useItemOn(LocalPlayer p, InteractionHand hand, BlockHitResult hit) {
            int sel = p.getInventory().getSelectedSlot();
            rig.toServer.add(() -> {
                rig.server.getInventory().setSelectedSlot(sel);
                rig.server.gameMode.useItemOn(rig.server, rig.level, rig.server.getItemInHand(hand), hand, hit);
            });
            return InteractionResult.SUCCESS;
        }
    }

    static final class FakeLevel extends ClientLevel {
        ServerLevel real;
        private FakeLevel() { super(null, null, null, null, 0, 0, null, false, 0L, 0); }
        @Override public BlockState getBlockState(BlockPos p) { return real.getBlockState(p); }
        @Override public FluidState getFluidState(BlockPos p) { return real.getFluidState(p); }
        @Override public BlockEntity getBlockEntity(BlockPos p) { return real.getBlockEntity(p); }
        @Override public int getMinY() { return real.getMinY(); }
        @Override public int getHeight() { return real.getHeight(); }
        @Override public boolean isClientSide() { return true; }
    }

    public MenuRig() {
        mc = TestClient.install(true);
        var srv = TestServer.get();
        feet = new BlockPos(8, 100, 8 + 32 * rigs++);
        for (BlockPos q : BlockPos.betweenClosed(feet.offset(-4, -1, -4), feet.offset(4, 4, 4)))
            level.setBlock(q, (q.getY() < feet.getY() ? Blocks.STONE : Blocks.AIR).defaultBlockState(), 2);
        // the server's side (as GameTestHelper makes its mock players)
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "rig" + rigs), false);
        server = new ServerPlayer(srv, level, cookie.gameProfile(), cookie.clientInformation());
        Connection c = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(new ChannelHandler[] {c});
        srv.getPlayerList().placeNewPlayer(c, server, cookie);
        server.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        Vec3 at = Vec3.atBottomCenterOf(feet);
        server.setPos(at.x, at.y, at.z);
        server.getInventory().clearContent();
        // the client's
        ClientLevel l0 = mc.level;
        FakeLevel lv = TestClient.blank(FakeLevel.class);
        lv.real = level;
        for (String f : new String[] {"connection", "registryAccess"}) TestClient.set(lv, f, get(l0, f));
        Object net = get(l0, "connection");
        TestClient.set(net, "recipes", new ClientRecipeContainer(srv.getRecipeManager().getSynchronizedItemProperties(), srv.getRecipeManager().getSynchronizedStonecutterRecipes()));
        TestClient.set(net, "fuelValues", level.fuelValues());
        TestClient.set(mc, "level", lv);
        client = TestClient.blank(FakePlayer.class);
        client.rig = this;
        TestClient.set(client, "level", lv);
        EntityEquipment eq = new EntityEquipment();
        TestClient.set(client, "equipment", eq);
        Inventory inv = new Inventory(client, eq);
        TestClient.set(client, "inventory", inv);
        InventoryMenu im = new InventoryMenu(inv, false, client);
        TestClient.set(client, "inventoryMenu", im);
        client.containerMenu = im;
        TestClient.set(client, "position", at);
        TestClient.set(client, "blockPosition", feet);
        TestClient.set(client, "bb", new AABB(at.x - 0.3, at.y, at.z - 0.3, at.x + 0.3, at.y + 1.8, at.z + 0.3));
        TestClient.set(client, "eyeHeight", 1.62f);
        TestClient.set(mc, "player", client);
        FakeMode gm = TestClient.blank(FakeMode.class);
        gm.rig = this;
        TestClient.set(mc, "gameMode", gm);
    }

    private static Object get(Object o, String field) {
        for (Class<?> c = o.getClass(); c != null; c = c.getSuperclass())
            for (var f : c.getDeclaredFields()) if (f.getName().equals(field)) {
                try { f.setAccessible(true); return f.get(o); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
            }
        throw new IllegalArgumentException(field);
    }

    /** Puts a stack in an inventory slot (0-8 the hotbar), on both sides. */
    public MenuRig give(int slot, ItemStack s) {
        server.getInventory().setItem(slot, s.copy());
        client.getInventory().setItem(slot, s.copy());
        return this;
    }

    /** Puts a block down (and, for a furnace, ticks it from now on). */
    public MenuRig block(BlockPos p, Block b) {
        level.setBlock(p, b.defaultBlockState(), 2);
        if (b == Blocks.FURNACE) furnace = p.immutable();
        return this;
    }

    /** Opens the block's menu, as a right click on it does. */
    public MenuRig open(BlockPos p) {
        server.openMenu(level.getBlockState(p).getMenuProvider(level, p));
        sync();
        return this;
    }

    /** What the client sent is done, one tick passes, and the server's contents come back. */
    public void serverTick() {
        while (!toServer.isEmpty()) toServer.poll().run();
        if (furnace != null && level.getBlockEntity(furnace) instanceof AbstractFurnaceBlockEntity f)
            AbstractFurnaceBlockEntity.serverTick(level, furnace, level.getBlockState(furnace), f);
        sync();
    }

    private void sync() {
        AbstractContainerMenu sm = server.containerMenu;
        if (sm.containerId != client.containerMenu.containerId) {
            client.containerMenu = sm instanceof FurnaceMenu ? new FurnaceMenu(sm.containerId, client.getInventory())
                : sm instanceof CraftingMenu ? new CraftingMenu(sm.containerId, client.getInventory()) : client.inventoryMenu;
        }
        fill(server.inventoryMenu, client.inventoryMenu);
        if (sm != server.inventoryMenu) fill(sm, client.containerMenu);
        if (sm instanceof AbstractFurnaceMenu) {
            var data = (net.minecraft.world.inventory.ContainerData) get(sm, "data");
            for (int i = 0; i < 4; i++) client.containerMenu.setData(i, data.get(i));
        }
    }

    private static void fill(AbstractContainerMenu from, AbstractContainerMenu to) {
        List<ItemStack> l = new ArrayList<>();
        for (var s : from.slots) l.add(s.getItem().copy());
        to.initializeContents(from.getStateId(), l, from.getCarried().copy());
    }

    /** How many of the item the server's player has in its 36 slots. */
    public int has(net.minecraft.world.item.Item it) {
        int n = 0;
        for (int i = 0; i < 36; i++) { ItemStack s = server.getInventory().getItem(i); if (s.is(it)) n += s.getCount(); }
        return n;
    }
}
