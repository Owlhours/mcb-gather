package mcbc;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.ClientRecipeBook;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.scores.Scoreboard;

/**
 * {@link TestClient} with a survival player in {@link TestServer}'s overworld: the client's level shows the server's own
 * chunks, a click on a chest opens the vanilla menu on the server's chest, and slot clicks run the vanilla menu code.
 * Baritone is a stand-in that puts the player beside the goal at once (or whatever {@link #onGoal} does).
 */
public final class TestPlayer {
    private TestPlayer() { }

    /** What Baritone does when told to go somewhere. */
    public static Consumer<Object> onGoal = g -> { };

    private static final class Chunks extends ClientChunkCache {
        private Chunks(ClientLevel l) { super(l, 2); }
        @Override public LevelChunk getChunk(int x, int z, ChunkStatus s, boolean load) { return TestServer.level().getChunk(x, z); }
        @Override public LevelLightEngine getLightEngine() { return TestServer.level().getLightEngine(); }
        @Override public boolean hasChunk(int x, int z) { return true; }
    }

    private static final class Net extends ClientPacketListener {
        private Net() { super(null, null, null); }
        @Override public void send(Packet<?> p) { }
        @Override public net.minecraft.client.multiplayer.PlayerInfo getPlayerInfo(UUID id) { return null; }
    }

    private static final class Mode extends MultiPlayerGameMode {
        private Mode() { super(null, null); }
        int ids = 0;

        @Override public void handleContainerInput(int id, int slot, int button, ContainerInput type, Player p) {
            if (p.containerMenu.containerId == id) p.containerMenu.clicked(slot, button, type, p);
        }

        @Override public InteractionResult useItemOn(LocalPlayer p, InteractionHand hand, BlockHitResult hit) {
            Level lv = TestServer.level();
            BlockState s = lv.getBlockState(hit.getBlockPos());
            Container c = s.getBlock() instanceof ChestBlock b ? ChestBlock.getContainer(b, s, lv, hit.getBlockPos(), true) : null;
            if (c == null) return InteractionResult.PASS;
            int id = ++ids;
            p.containerMenu = c.getContainerSize() == 54 ? ChestMenu.sixRows(id, p.getInventory(), c) : ChestMenu.threeRows(id, p.getInventory(), c);
            return InteractionResult.SUCCESS;
        }
    }

    private static final class Body extends LocalPlayer {
        private Body(Minecraft mc, ClientLevel l, ClientPacketListener n) { super(mc, l, n, null, new ClientRecipeBook(), Input.EMPTY, false, null); }
        @Override public void closeContainer() { containerMenu.removed(this); containerMenu = inventoryMenu; }
        @Override public void sendSystemMessage(Component c) { }
        @Override public void updateTutorialInventoryAction(net.minecraft.world.item.ItemStack a, net.minecraft.world.item.ItemStack b, net.minecraft.world.inventory.ClickAction c) { }
        @Override public boolean isCreative() { return false; }
        @Override public boolean isSpectator() { return false; }
    }

    /** The client with a player standing at {@code feet}. */
    public static Minecraft install(BlockPos feet) {
        mcb.mc.BlockFacts.install();
        Minecraft mc = TestClient.install(true);
        ClientPacketListener net = TestClient.blank(Net.class);
        TestClient.set(net, "enabledFeatures", TestServer.get().getWorldData().enabledFeatures());
        TestClient.set(net, "localGameProfile", new GameProfile(UUID.nameUUIDFromBytes(new byte[] {1}), "tester"));
        TestClient.set(net, "scoreboard", new Scoreboard());
        TestClient.set(net, "playerInfoMap", new HashMap<>());
        TestClient.set(net, "fuelValues", TestServer.level().fuelValues());
        ClientLevel level = mc.level;
        var reg = level.registryAccess();
        TestClient.copy(Level.class, TestServer.level(), level);
        TestClient.set(level, "registryAccess", reg);
        TestClient.set(level, "isClientSide", true);
        TestClient.set(level, "connection", net);
        TestClient.set(level, "minecraft", mc);
        TestClient.set(level, "chunkSource", TestClient.blank(Chunks.class));
        try { TestClient.set(mc, "gameDirectory", Files.createTempDirectory("mcbc-client").toFile()); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        Mode mode = TestClient.blank(Mode.class);
        TestClient.set(mc, "gameMode", mode);
        TestClient.set(mc, "pendingRunnables", new java.util.concurrent.ConcurrentLinkedQueue<Runnable>());   // (Baritone says it found no settings file)
        TestClient.set(mc, "gui", TestClient.blank(Gui.class));
        Options o = TestClient.blank(Options.class);
        for (String k : new String[] {"Up", "Left", "Down", "Right", "Jump", "Shift", "Inventory", "Use", "Attack"})
            TestClient.set(o, "key" + k, new KeyMapping("test." + k, -1, KeyMapping.Category.MISC));
        TestClient.set(mc, "options", o);
        LocalPlayer p = new Body(mc, level, net);
        TestClient.set(mc, "player", p);
        p.setOnGround(true);
        stand(p, feet);
        baritone();
        return mc;
    }

    public static void stand(LocalPlayer p, BlockPos feet) { p.setPos(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5); }

    /** As if SupplyStock's read of the server came back with this. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void seen(BlockPos p, java.util.Map<net.minecraft.world.item.Item, Integer> items, long atMs) {
        try {
            var f = SupplyStock.class.getDeclaredField("SEEN");
            f.setAccessible(true);
            ((java.util.Map) f.get(null)).put(p, new SupplyStock.Seen(items, items, atMs, true));
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
    }

    /** Baritone's API answered by a stand-in: never busy; a goal is handed to {@link #onGoal}. */
    private static void baritone() {
        InvocationHandler[] h = new InvocationHandler[1];
        h[0] = (self, m, a) -> {
            if (m.getName().equals("hashCode") && m.getParameterCount() == 0) return System.identityHashCode(self);
            if (m.getName().equals("equals")) return self == a[0];
            if (m.getName().equals("toString")) return "stand-in";
            if (m.getName().equals("setGoalAndPath")) onGoal.accept(a[0]);
            Class<?> r = m.getReturnType();
            if (r == boolean.class) return false;
            if (r == int.class) return 0;
            if (r == double.class) return 0.0;
            if (r.isInterface() && r.getName().startsWith("baritone.")) return Proxy.newProxyInstance(r.getClassLoader(), new Class<?>[] {r}, h[0]);
            return null;
        };
        ClassLoader l = TestPlayer.class.getClassLoader();
        baritone.api.BaritoneAPI.getSettings();   // (its class sets up the real one when first used: before the stand-in goes in)
        TestClient.set(baritone.api.BaritoneAPI.class, null, "provider",
            Proxy.newProxyInstance(l, new Class<?>[] {baritone.api.IBaritoneProvider.class}, h[0]));
    }
}
