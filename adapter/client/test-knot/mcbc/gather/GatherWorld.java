package mcbc.gather;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import mcb.gather.Source;
import mcb.gather.Step;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.entity.TransientEntitySectionManager;

/**
 * A client world for the tests of a gathering run: air everywhere but the blocks a test sets, a real player, the real
 * Baritone (which takes orders and holds them, but is never ticked: nothing walks or mines by itself). The game mode
 * only notes what is broken by hand.
 */
final class GatherWorld {
    /** The player: sends nothing. */
    static class Player extends LocalPlayer {
        Player(Minecraft mc, ClientLevel level, ClientPacketListener net) { super(mc, level, net, null, null, null, false, null); }

        @Override public void swing(InteractionHand hand) { }
    }

    /** Breaks nothing, sends nothing; notes the last block asked for. A hotbar swap in the inventory is made. */
    static final class Hands extends MultiPlayerGameMode {
        BlockPos breaking;

        Hands(Minecraft mc) { super(mc, null); }

        @Override public boolean continueDestroyBlock(BlockPos p, Direction face) { breaking = p; return true; }

        @Override public void stopDestroyBlock() { breaking = null; }

        @Override public void handleContainerInput(int containerId, int slot, int button, ContainerInput type, net.minecraft.world.entity.player.Player p) {
            if (containerId != p.inventoryMenu.containerId || type != ContainerInput.SWAP) return;
            var inv = p.getInventory();
            int from = slot >= 36 ? slot - 36 : slot;
            var held = inv.getItem(button);
            inv.setItem(button, inv.getItem(from));
            inv.setItem(from, held);
        }
    }

    /** Chunks made when asked for, within 8 of the player; unloaded beyond. (Made with TestClient.blank.) */
    static final class Chunks extends ClientChunkCache {
        Map<Long, LevelChunk> chunks;
        GatherWorld w;

        private Chunks() { super(null, 0); }

        @Override public LevelChunk getChunk(int x, int z, ChunkStatus status, boolean load) {
            boolean near = w.player == null || Math.abs(x - (w.player.getBlockX() >> 4)) <= 8 && Math.abs(z - (w.player.getBlockZ() >> 4)) <= 8;
            return near ? w.chunk(x, z) : load ? w.empty : null;
        }
    }

    final Minecraft mc = TestClient.install(true);
    final ServerLevel server = TestServer.level();
    final Chunks chunks = TestClient.blank(Chunks.class);
    final LevelChunk empty = new LevelChunk(server, new ChunkPos(100000, 100000));
    Player player;
    final Hands hands;

    GatherWorld(BlockPos at) {
        chunks.chunks = new java.util.concurrent.ConcurrentHashMap<>();   // (Baritone reads the world from several threads)
        chunks.w = this;
        ClientLevel level = mc.level;
        Object registries = level.registryAccess();
        for (Field f : Level.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            try { TestClient.set(Level.class, level, f.getName(), f.get(server)); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        }
        TestClient.set(level, "registryAccess", registries);
        TestClient.set(level, "isClientSide", true);
        TestClient.set(level, "chunkSource", chunks);
        TestClient.set(level, "worldBorder", new WorldBorder());
        TestClient.set(level, "entityStorage", new TransientEntitySectionManager<>(Entity.class, null));
        ClientPacketListener net = (ClientPacketListener) get(ClientLevel.class, level, "connection");
        TestClient.set(net, "localGameProfile", new GameProfile(UUID.randomUUID(), "bot"));
        TestClient.set(mc, "gameThread", Thread.currentThread());
        TestClient.set(mc, "gameDirectory", new java.io.File("."));
        Options o = TestClient.blank(Options.class);
        for (String k : List.of("keyUp", "keyJump", "keyAttack")) TestClient.set(o, k, TestClient.blank(KeyMapping.class));
        TestClient.set(mc, "options", o);
        hands = new Hands(mc);
        mc.gameMode = hands;
        player = new Player(mc, level, net);
        mc.player = player;
        put(at);
        // (Baritone is one for the life of the game and was made with the first test's client: give it this one's)
        renew(baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone(), new java.util.IdentityHashMap<>());
        GatherBaritone.cancel();
        BaseGuard.clear();
    }

    /** Every Minecraft field of Baritone's objects becomes this client. */
    private void renew(Object o, Map<Object, Boolean> seen) {
        if (o == null || seen.put(o, true) != null) return;
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
            if (f.getType() == Minecraft.class) UNSAFE.putObject(o, UNSAFE.objectFieldOffset(f), mc);   // (by offset: Baritone's fields share names)
            else if (f.getType().getName().startsWith("baritone.") && !f.getType().getName().contains("Settings")) renew(get(c, o, f), seen);
        }
    }

    private static final sun.misc.Unsafe UNSAFE = (sun.misc.Unsafe) get(sun.misc.Unsafe.class, null, "theUnsafe");

    static Object get(Class<?> c, Object o, String field) {
        try { return get(c, o, c.getDeclaredField(field)); } catch (NoSuchFieldException e) { throw new IllegalArgumentException(e); }
    }

    private static Object get(Class<?> c, Object o, Field f) {
        try { f.setAccessible(true); return f.get(o); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    LevelChunk chunk(int x, int z) { return chunks.chunks.computeIfAbsent(ChunkPos.pack(x, z), k -> new LevelChunk(server, new ChunkPos(x, z))); }

    /** Puts the player's feet into the cell. */
    void put(BlockPos p) { player.setPos(p.getX() + 0.5, p.getY(), p.getZ() + 0.5); }

    void block(BlockPos p, Block b) {
        BlockState s = b.defaultBlockState();
        LevelChunk c = chunk(p.getX() >> 4, p.getZ() >> 4);
        c.getSection(c.getSectionIndex(p.getY())).setBlockState(p.getX() & 15, p.getY() & 15, p.getZ() & 15, s);
    }

    void inWater(boolean in) { TestClient.set(Entity.class, player, "wasTouchingWater", in); }

    /** A run whose base is one chest that was looked into (margin blocks around it); null = no base. */
    GatherRun run(BlockPos chest, int margin) {
        Storage st = null;
        if (chest != null) {
            st = new Storage(chest, 32);
            Storage.Box b = new Storage.Box(chest, null, "chest");
            b.read = true;
            st.boxes.add(b);
            st.setBase(margin);
        }
        return new GatherRun("test", null, player.blockPosition(), player.blockPosition(), Map.of(), new LinkedHashMap<>(), null, st);
    }

    static Step.Gather gather(String item, int n, String block, String... tools) {
        return new Step.Gather(item, n, new Source(item, List.of(block), List.of(tools), 1));
    }

    /** The blocks Baritone's mining was told to leave alone (its blacklist, the second list of positions it keeps). */
    static List<?> leftOut() {
        Object m = baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone().getMineProcess();
        int n = 0;
        for (Field f : m.getClass().getDeclaredFields())
            if (f.getType() == List.class && f.getGenericType().getTypeName().contains("BlockPos") && ++n == 2) return (List<?>) get(m.getClass(), m, f);
        throw new IllegalStateException("no blacklist in " + m.getClass());
    }
}
