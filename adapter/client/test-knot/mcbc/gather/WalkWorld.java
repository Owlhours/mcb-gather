package mcbc.gather;

import java.util.HashMap;
import java.util.Map;
import mcbc.BotInput;
import mcbc.TestClient;
import mcbc.TestServer;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A made-up client world for the walker's tests: a level whose blocks come from a function, a player with a position, and a
 * coarse stand-in for the movement (sideways as on plain ground, up one with jump held, down to the floor at once).
 * OwnWalk itself, its planner, the game's block shapes and the mod's block tables are the real ones.
 */
final class WalkWorld {
    interface Cells { BlockState at(int x, int y, int z); }

    static final BlockState AIR = Blocks.AIR.defaultBlockState(), STONE = Blocks.STONE.defaultBlockState(), WATER = Blocks.WATER.defaultBlockState();

    final Minecraft mc;
    final Level level;
    final Me me;
    int placed;

    /** A world of its own, with a walker that has seen no other. */
    WalkWorld(Cells cells, double x, double y, double z) { this(cells, x, y, z, true); }

    /** @param freshWalker false: the walker comes from the world before, as in a client that leaves one world and joins the next */
    WalkWorld(Cells cells, double x, double y, double z, boolean freshWalker) {
        if (freshWalker) TestClient.set(OwnWalk.class, null, "plan", null);
        TestServer.get();
        mc = TestClient.install(true);
        level = TestClient.blank(Level.class);
        level.cells = cells;
        level.put = new HashMap<>();
        Chunks chunks = TestClient.blank(Chunks.class);
        chunks.chunk = TestClient.blank(LevelChunk.class);
        level.chunks = chunks;
        TestClient.set(mc, "level", level);
        TestClient.set(mc, "pendingRunnables", new java.util.concurrent.ConcurrentLinkedQueue<Runnable>());   // (Baritone says there that it found no settings file)
        try { TestClient.set(mc, "gameDirectory", java.nio.file.Files.createTempDirectory("mcbc-client").toFile()); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        noBaritone();
        me = TestClient.blank(Me.class);
        TestClient.set(me, "level", level);
        TestClient.set(me, "eyeHeight", 1.62f);
        TestClient.set(me, "minecraft", mc);
        TestClient.set(mc, "gui", TestClient.blank(net.minecraft.client.gui.Gui.class));
        me.inv = new Inventory(me, new EntityEquipment());
        TestClient.set(mc, "player", me);
        Options o = TestClient.blank(Options.class);
        KeyMapping attack = TestClient.blank(KeyMapping.class);
        TestClient.set(o, "keyAttack", attack);
        TestClient.set(mc, "options", o);
        Hands h = TestClient.blank(Hands.class);
        h.w = this;
        TestClient.set(mc, "gameMode", h);
        TestClient.set(me, "inventoryMenu", TestClient.blank(InventoryMenu.class));
        me.containerMenu = me.inventoryMenu;
        me.ground = true;
        at(x, y, z);
        OwnWalk.cancel();
        BaseGuard.clear();
        GatherRun.current = null;
        AimFree.digTarget = null;
        mcb.mc.BlockFacts.install();
    }

    /** A Baritone that does nothing and is never under way (GatherWalk.cancel stops it too). */
    private static void noBaritone() {
        var h = new java.lang.reflect.InvocationHandler[1];
        h[0] = (o, m, a) -> {
            Class<?> r = m.getReturnType();
            if (r == boolean.class) return false;
            if (r.isInterface() && r.getName().startsWith("baritone.")) return java.lang.reflect.Proxy.newProxyInstance(r.getClassLoader(), new Class<?>[] {r}, h[0]);
            return null;
        };
        baritone.api.BaritoneAPI.getSettings();   // (first use sets up the real one: before the stand-in goes in)
        TestClient.set(baritone.api.BaritoneAPI.class, null, "provider", java.lang.reflect.Proxy.newProxyInstance(WalkWorld.class.getClassLoader(),
            new Class<?>[] {baritone.api.IBaritoneProvider.class}, h[0]));
    }

    void at(double x, double y, double z) {
        TestClient.set(me, "position", new Vec3(x, y, z));
        TestClient.set(me, "blockPosition", BlockPos.containing(x, y, z));
    }

    BotInput keys() { return (BotInput) me.input; }

    private boolean solid(double x, double y, double z) {
        BlockPos p = BlockPos.containing(x, y, z);
        BlockState s = level.getBlockState(p);
        if (s.getBlock() instanceof DoorBlock) {   // (its leaf only, 3 thick: one can stand in the cell with the door shut)
            for (var b : s.getCollisionShape(level, p).toAabbs())
                if (x + 0.3 > p.getX() + b.minX && x - 0.3 < p.getX() + b.maxX && z + 0.3 > p.getZ() + b.minZ && z - 0.3 < p.getZ() + b.maxZ) return true;
            return false;
        }
        return !level.getBlockState(p).getCollisionShape(level, p).isEmpty();
    }

    private double vx, vz;

    /** One client tick: the walker, then the coarse movement (sideways the game's own on plain ground: a speed that keeps 0.546 of
     *  itself a tick and gains 0.098 walking, 0.127 sprinting, 0.029 sneaking; it slides on a little after the keys are let go). */
    void tick() {
        level.time++;
        OwnWalk.tick(mc);
        BotInput in = me.input instanceof BotInput b ? b : null;
        double x = me.getX(), y = me.getY(), z = me.getZ();
        double a = Math.toRadians(me.getYRot()), gain = in == null || !in.forward ? 0 : in.sneak ? 0.029 : in.sprint ? 0.1274 : 0.098;
        vx = vx * 0.546 - Math.sin(a) * gain;
        vz = vz * 0.546 + Math.cos(a) * gain;
        double nx = x + vx, nz = z + vz;
        boolean up = in != null && in.jump && !solid(x, y + 2, z) && !solid(nx, y + 1, nz) && !solid(nx, y + 2, nz);
        if (solid(nx, y, nz) || solid(nx, y + 1, nz)) { if (up) y += 1; else { nx = x; nz = z; vx = vz = 0; } }
        else if (in != null && in.jump && !in.forward && !solid(x, y + 2, z)) y += 1;
        if (in != null && in.sneak && !held(nx, y, nz)) { nx = x; nz = z; vx = vz = 0; }
        if (!(in != null && in.jump)) for (int i = 0; i < 60 && !held(nx, y, nz); i++) y -= 1;
        at(nx, y, nz);
    }

    /** Something under the player's box (0.6 wide). */
    private boolean held(double x, double y, double z) {
        for (double dx : new double[] {-0.3, 0.3}) for (double dz : new double[] {-0.3, 0.3}) if (solid(x + dx, y - 1, z + dz)) return true;
        return false;
    }

    static final class Level extends ClientLevel {
        Cells cells; Map<BlockPos, BlockState> put; Chunks chunks; long time;
        Level() { super(null, null, null, null, 0, 0, null, false, 0, 0); }
        @Override public BlockState getBlockState(BlockPos p) { BlockState s = put.get(p); return s != null ? s : cells.at(p.getX(), p.getY(), p.getZ()); }
        @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
        @Override public ClientChunkCache getChunkSource() { return chunks; }
        @Override public long getGameTime() { return time; }
        @Override public int getMinY() { return -64; }
        @Override public int getHeight() { return 384; }
        @Override public int getHeight(Heightmap.Types t, int x, int z) {
            for (int y = 319; y > -64; y--) if (!cells.at(x, y, z).isAir()) return y + 1;
            return -64;
        }
        @Override public boolean canSeeSky(BlockPos p) { return p.getY() >= getHeight(Heightmap.Types.MOTION_BLOCKING, p.getX(), p.getZ()); }
    }

    static final class Chunks extends ClientChunkCache {
        LevelChunk chunk;
        Chunks() { super(null, 0); }
        @Override public LevelChunk getChunk(int x, int z, ChunkStatus s, boolean load) { return chunk; }
    }

    static final class Me extends LocalPlayer {
        Inventory inv; boolean ground, inWater, underWater;
        Me() { super(null, null, null, null, null, null, false, null); }
        @Override public boolean onGround() { return ground; }
        @Override public boolean isInWater() { return inWater; }
        @Override public boolean isUnderWater() { return underWater; }
        @Override public boolean onClimbable() { return false; }
        @Override public Vec3 getDeltaMovement() { return Vec3.ZERO; }
        @Override public float getHealth() { return 20; }
        @Override public int getAirSupply() { return 300; }
        @Override public int getMaxAirSupply() { return 300; }
        @Override public Inventory getInventory() { return inv; }
        @Override public ItemStack getMainHandItem() { return inv.getItem(inv.getSelectedSlot()); }
        @Override public void swing(InteractionHand h) { }
        @Override public void sendSystemMessage(net.minecraft.network.chat.Component c) { }
        @Override public double blockInteractionRange() { return 4.5; }
    }

    /** The clicks the walker makes: a hotbar swap, a block put down, a door opened. */
    static final class Hands extends MultiPlayerGameMode {
        WalkWorld w;
        Hands() { super(null, null); }
        @Override public void handleContainerInput(int id, int slot, int button, ContainerInput in, Player p) {
            ItemStack a = w.me.inv.getItem(slot), b = w.me.inv.getItem(button);
            w.me.inv.setItem(slot, b); w.me.inv.setItem(button, a);
        }
        @Override public InteractionResult useItemOn(LocalPlayer p, InteractionHand h, BlockHitResult hit) {
            BlockState s = w.level.getBlockState(hit.getBlockPos());
            if (s.getBlock() instanceof DoorBlock) {
                boolean open = s.getValue(DoorBlock.OPEN);
                for (int dy = -1; dy <= 1; dy++) {
                    BlockPos q = hit.getBlockPos().above(dy);
                    if (w.level.getBlockState(q).is(s.getBlock())) w.level.put.put(q, w.level.getBlockState(q).setValue(DoorBlock.OPEN, !open));
                }
                return InteractionResult.SUCCESS;
            }
            ItemStack held = p.getMainHandItem();
            BlockPos at = s.canBeReplaced() ? hit.getBlockPos() : hit.getBlockPos().relative(hit.getDirection());
            if (!(held.getItem() instanceof BlockItem b) || !w.level.getBlockState(at).canBeReplaced()) return InteractionResult.FAIL;
            w.level.put.put(at.immutable(), b.getBlock().defaultBlockState());
            held.shrink(1);
            w.placed++;
            return InteractionResult.SUCCESS;
        }
    }
}
