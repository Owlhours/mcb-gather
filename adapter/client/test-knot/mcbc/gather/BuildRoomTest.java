package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.authlib.GameProfile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;
import mcb.gather.BlazeFight;
import mcb.gather.BlazeRoom;
import mcbc.TestServer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/**
 * {@link BlazeRoom} at the game's own spawner in the Nether of a real server: the platform of a fortress as the game makes it (NetherFortressPieces.MonsterThrone)
 * at the end of a bridge in open air, up to 6 blazes there already, their balls, fires and knockback, the kit with its real wear, blocks put and eaten food by the
 * game's own rules. Only the player's client is made up: it sees LAG ticks late, its keys arrive LAG ticks late, it reaches 4.5 and 3 blocks.
 */
class BuildRoomTest {
    private static final BlockPos MID = new BlockPos(8, 100, 8);
    private static int env(String name, int or) { return Integer.parseInt(System.getenv().getOrDefault(name, "" + or)); }
    /** Runs per test (MCBC_ROOMS). */
    private static final int ROOMS = env("MCBC_ROOMS", 5);
    private static boolean cleared;

    private static final class Site {
        final ServerLevel level = TestServer.get().getLevel(Level.NETHER);
        final ServerPlayer p;
        final BlazeFight.Room room = new BlazeFight.Room(MID.getX() + 0.5, MID.getY(), MID.getZ() + 0.5, 1, 0);
        final BlazeRoom b;
        final ArrayDeque<BlazeRoom.Act> acts = new ArrayDeque<>();
        final ArrayDeque<Object[]> views = new ArrayDeque<>();
        final Map<String, Integer> count = new TreeMap<>();
        String last = "";
        final Set<Integer> shots = new HashSet<>(), met = new HashSet<>();
        final List<String> hurts = new ArrayList<>();
        final int lag;
        int t, fell;
        float before = 20, lost, lostBuilding;
        double vy;
        Vec3 push = Vec3.ZERO;
        boolean eating;

        Site(BlazeRoom.Tactics how, int lag, Difficulty d, int there, long seed) throws Exception {
            this.lag = lag;
            b = new BlazeRoom(room, how);
            var server = TestServer.get();
            server.setDifficulty(d, true);
            server.getPlayerList().setViewDistance(3);
            var profile = new GameProfile(UUID.randomUUID(), "room");
            var cookie = CommonListenerCookie.createInitial(profile, false);
            p = new ServerPlayer(server, level, profile, cookie.clientInformation()) { @Override public GameType gameMode() { return GameType.SURVIVAL; } };
            var c = new Connection(PacketFlow.SERVERBOUND);
            new io.netty.channel.embedded.EmbeddedChannel(c);
            server.getPlayerList().placeNewPlayer(c, p, cookie);
            if (p.level() != level) p.teleportTo(level, room.x() - 21, room.y() - 3, room.z(), Set.of(), -90, 0, true);
            var loaded = ServerGamePacketListenerImpl.class.getDeclaredMethod("markClientLoaded");
            loaded.setAccessible(true);
            loaded.invoke(p.connection);
            p.setGameMode(GameType.SURVIVAL);
            for (int x = -3; x <= 2; x++) for (int z = -2; z <= 2; z++) level.setChunkForced(x, z, true);
            arena();
            p.snapTo(room.x() - 21, room.y() - 3, room.z(), -90, 0);
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            var inv = p.getInventory();
            inv.setItem(0, new ItemStack(Items.IRON_SWORD));
            inv.setItem(1, new ItemStack(Items.COBBLESTONE, 64));
            inv.setItem(2, new ItemStack(Items.COBBLESTONE_SLAB, 8));
            inv.setItem(3, new ItemStack(Items.IRON_PICKAXE));
            inv.setItem(4, new ItemStack(Items.COOKED_BEEF, 16));
            inv.setItem(5, new ItemStack(Items.TORCH, 16));
            inv.setItem(9, new ItemStack(Items.COBBLESTONE, 64));
            inv.setItem(10, new ItemStack(Items.COBBLESTONE, 64));
            inv.setItem(11, new ItemStack(Items.IRON_SWORD));
            inv.setItem(12, new ItemStack(Items.SHIELD));
            var poll = net.minecraft.server.MinecraftServer.class.getDeclaredMethod("pollTaskInternal");
            poll.setAccessible(true);
            for (int i = 0; i < 20000 && !(level.isPositionEntityTicking(MID) && level.isPositionEntityTicking(MID.offset(-24, 0, -12)) && level.isPositionEntityTicking(MID.offset(12, 0, 12))); i++) {
                level.tick(() -> true);
                while ((boolean) poll.invoke(server) | level.getChunkSource().pollTask()) { }
                Thread.sleep(1);
            }
            if (!level.isPositionEntityTicking(MID)) throw new IllegalStateException("the arena does not tick");
            Random rnd = new Random(seed);
            // those there already: anywhere in the air round the platform
            for (int i = 0, n = 0; n < there && i < 1000; i++) {
                Blaze z = new Blaze(EntityTypes.BLAZE, level);
                z.snapTo(room.x() - 7 + rnd.nextDouble() * 14, room.y() + rnd.nextDouble() * 5, room.z() - 7 + rnd.nextDouble() * 14, 0, 0);
                if (!level.noCollision(z)) continue;
                level.addFreshEntity(z);
                n++;
            }
            level.setBlock(MID, Blocks.SPAWNER.defaultBlockState(), Block.UPDATE_ALL);
            var be = (SpawnerBlockEntity) level.getBlockEntity(MID);
            be.setEntityId(EntityTypes.BLAZE, level.getRandom());
            var delay = net.minecraft.world.level.BaseSpawner.class.getDeclaredField("spawnDelay");
            delay.setAccessible(true);
            delay.setInt(be.getSpawner(), there == 0 ? 20 : 1 + rnd.nextInt(800));   // (20: nobody was here yet)
        }

        void fill(int a, int y, int c, int a2, int y2, int c2, BlockState s) {
            for (BlockPos q : BlockPos.betweenClosed(MID.offset(a, y, c), MID.offset(a2, y2, c2))) if (level.getBlockState(q) != s) level.setBlock(q, s, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }

        /** The platform, by the numbers of NetherFortressPieces.MonsterThrone (its z is a + 5, its x c + 3, its y ours + 5), and a bridge. */
        void arena() {
            BlockState air = Blocks.AIR.defaultBlockState(), brick = Blocks.NETHER_BRICKS.defaultBlockState();
            for (int x = -3; x <= 2; x++) for (int z = -2; z <= 2; z++) level.getChunk(x, z);
            if (!cleared) fill(-30, -20, -20, 20, 20, 20, air);
            else fill(-25, -6, -8, 9, 9, 8, air);
            cleared = true;
            int[][] boxes = {{1, 0, 0, 5, 1, 7}, {1, 2, 1, 5, 2, 7}, {1, 3, 2, 5, 3, 7}, {1, 4, 3, 5, 4, 7}, {1, 2, 0, 1, 4, 2}, {5, 2, 0, 5, 4, 2}, {1, 5, 2, 1, 5, 3},
                {5, 5, 2, 5, 5, 3}, {0, 5, 3, 0, 5, 8}, {6, 5, 3, 6, 5, 8}, {1, 5, 8, 5, 5, 8}, {0, -15, 0, 6, -1, 6}};
            for (int[] q : boxes) fill(q[2] - 5, q[1] - 5, q[0] - 3, q[5] - 5, q[4] - 5, q[3] - 3, brick);
            List<BlockPos> fences = new ArrayList<>();
            int[][] f = {{1, 6, 3, 1, 6, 3}, {5, 6, 3, 5, 6, 3}, {0, 6, 3, 0, 6, 8}, {6, 6, 3, 6, 6, 8}, {1, 6, 8, 5, 6, 8}, {1, 7, 8, 5, 7, 8}, {2, 8, 8, 4, 8, 8}};
            for (int[] q : f) for (BlockPos z : BlockPos.betweenClosed(MID.offset(q[2] - 5, q[1] - 5, q[0] - 3), MID.offset(q[5] - 5, q[4] - 5, q[3] - 3))) fences.add(z.immutable());
            for (BlockPos z : fences) level.setBlock(z, Blocks.NETHER_BRICK_FENCE.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            for (BlockPos z : fences) level.setBlock(z, Block.updateFromNeighbourShapes(level.getBlockState(z), level, z), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            fill(-24, -5, -2, -6, -4, 2, brick);
            for (int s : new int[] {-2, 2}) fill(-24, -3, s, -6, -3, s, brick);
        }

        BlazeRoom.Is is(int x, int y, int z) {
            BlockPos q = new BlockPos(x, y, z);
            return BlazeRun.is(level, q);
        }

        int delay() {
            if (!(level.getBlockEntity(MID) instanceof SpawnerBlockEntity b)) return -1;
            try {
                var d = net.minecraft.world.level.BaseSpawner.class.getDeclaredField("spawnDelay");
                d.setAccessible(true);
                return d.getInt(b.getSpawner());
            } catch (ReflectiveOperationException x) { throw new IllegalStateException(x); }
        }

        List<Entity> near() { return level.getEntities((Entity) null, new AABB(MID).inflate(30), Entity::isAlive); }

        void end() {
            for (Entity e : level.getEntities((Entity) null, new AABB(MID).inflate(150), e -> !(e instanceof ServerPlayer))) e.discard();
            level.setBlock(MID, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            TestServer.get().getPlayerList().remove(p);
        }

        void tick() {
            t++;
            int delay = delay();
            p.setDeltaMovement(Vec3.ZERO);
            p.hurtMarked = false;
            level.tick(() -> true);
            if (delay >= 0 && delay() == delay) ((SpawnerBlockEntity) level.getBlockEntity(MID)).getSpawner().serverTick(level, MID);
            p.doTick();
            if (p.getHealth() < before) {
                lost += before - p.getHealth();
                if (b.closedAt() < 0) lostBuilding += before - p.getHealth();
                double[] at = at();
                hurts.add(String.format("%d:%s%.1f@%.1f,%.1f,%.1f", t, p.getLastDamageSource() == null ? "?" : p.getLastDamageSource().getMsgId(), before - p.getHealth(), at[0], at[1], at[2]));
            }
            before = p.getHealth();
            if (!p.isAlive()) return;
            if (p.getY() < room.y() - 9) { fell++; p.setHealth(0); return; }
            List<BlazeFight.Blaze> bs = new ArrayList<>();
            List<BlazeFight.Ball> balls = new ArrayList<>();
            List<double[]> rods = new ArrayList<>(), fires = new ArrayList<>();
            for (Entity e : near()) {
                if (e instanceof Blaze z) {
                    met.add(z.getId());
                    bs.add(new BlazeFight.Blaze(z.getId(), z.getX(), z.getY(), z.getZ(), z.isOnFire()));
                } else if (e instanceof SmallFireball z) {
                    balls.add(new BlazeFight.Ball(z.getX(), z.getY(), z.getZ(), z.getX() - z.xo, z.getY() - z.yo, z.getZ() - z.zo));
                    if (shots.add(z.getId())) count.merge(b.closedAt() < 0 ? "balls while building" : b.roofedAt() < 0 ? "balls, no roof" : "balls, room", 1, Integer::sum);
                } else if (e instanceof ItemEntity i && i.getItem().is(Items.BLAZE_ROD) && Math.abs(i.getX() - room.x()) < 3 && Math.abs(i.getZ() - room.z()) < 3 && Math.abs(i.getY() - room.y()) < 1.5) rods.add(new double[] {i.getX(), i.getY(), i.getZ()});
            }
            for (BlockPos q : BlockPos.betweenClosed(MID.offset(-4, 0, -4), MID.offset(4, 0, 4))) if (level.getBlockState(q).is(Blocks.FIRE)) fires.add(new double[] {q.getX() + 0.5, q.getY(), q.getZ() + 0.5});
            // the world as the client has it: as it was LAG ticks ago
            Map<BlockPos, BlazeRoom.Is> world = new java.util.HashMap<>();
            for (BlockPos q : BlockPos.betweenClosed(MID.offset(-9, -5, -4), MID.offset(4, 4, 4))) world.put(q.immutable(), is(q.getX(), q.getY(), q.getZ()));
            views.add(new Object[] {bs, balls, rods, fires, world});
            if (views.size() <= lag) return;
            Object[] v = views.poll();
            @SuppressWarnings("unchecked") Map<BlockPos, BlazeRoom.Is> w = (Map<BlockPos, BlazeRoom.Is>) v[4];
            BlazeRoom.World seen = (x, y, z) -> { var k = w.get(new BlockPos(x, y, z)); return k != null ? k : is(x, y, z); };
            @SuppressWarnings("unchecked") BlazeRoom.Act now = b.tick(new BlazeFight.Me(p.getX(), p.getY(), p.getZ(), p.getHealth(), p.getAttackStrengthScale(0.5f) >= 1f),
                (List<BlazeFight.Blaze>) v[0], (List<BlazeFight.Ball>) v[1], (List<double[]>) v[2], (List<double[]>) v[3], seen);
            acts.add(now);
            // what a hit throws it by: the server sets it, and tells the client if hurtMarked (not when the shield took all of it)
            Vec3 thrown = p.getDeltaMovement();
            if (p.hurtMarked && thrown.horizontalDistance() > 0.05) { push = new Vec3(thrown.x, 0, thrown.z); vy = Math.max(vy, thrown.y); count.merge("thrown", 1, Integer::sum); }
            act(acts.size() <= lag ? null : acts.poll());
        }

        double[] at() { return new double[] {p.getX() - room.x(), p.getY() - room.y(), p.getZ() - room.z()}; }

        boolean hold(Predicate<ItemStack> what) {
            var inv = p.getInventory();
            if (what.test(inv.getSelectedItem())) return true;
            for (int i = 0; i < 36; i++) if (what.test(inv.getItem(i))) {
                if (i < 9) inv.setSelectedSlot(i);
                else { ItemStack s = inv.getItem(i); inv.setItem(i, inv.getSelectedItem()); inv.setItem(inv.getSelectedSlot(), s); }
                return true;
            }
            return false;
        }

        void look(double x, double y, double z) {
            Vec3 eye = p.getEyePosition();
            double dx = x - eye.x, dy = y - eye.y, dz = z - eye.z;
            p.setYRot((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f);
            p.setYHeadRot(p.getYRot());
            p.setXRot((float) -(Mth.atan2(dy, Math.hypot(dx, dz)) * Mth.RAD_TO_DEG));
        }

        /** Legs: the client's own movement, near enough: 0.21 a tick, 0.065 sneaking, a fifth of it behind a shield, jumps, being thrown. */
        void move(double gx, double gz, boolean walk, boolean jump) {
            double dx = gx - p.getX(), dz = gz - p.getZ(), g = Math.hypot(dx, dz), s = Math.min(g, (p.isCrouching() ? 0.065 : 0.21) * (p.isUsingItem() ? 0.2 : 1));
            Vec3 step = walk && g > 0.05 ? new Vec3(dx / g * s, 0, dz / g * s) : Vec3.ZERO;
            if (jump && p.onGround()) vy = 0.42;
            double y = p.getY();
            p.move(MoverType.SELF, step.add(push).add(0, vy, 0));
            push = push.length() < 0.01 ? Vec3.ZERO : push.scale(p.onGround() ? 0.55 : 0.91);
            boolean stopped = Math.abs(p.getY() - y - vy) > 1e-4;
            vy = p.onGround() || stopped && vy > 0 ? 0 : vy;
            vy = (vy - 0.08) * 0.98;
        }

        void shield(boolean up) {
            if (up) { if (!p.isUsingItem()) p.startUsingItem(InteractionHand.OFF_HAND); } else if (p.isUsingItem()) p.stopUsingItem();
        }

        void act(BlazeRoom.Act a) {
            if (a == null) { move(0, 0, false, false); return; }
            if (p.getOffhandItem().isEmpty()) for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).is(Items.SHIELD)) {
                p.setItemSlot(EquipmentSlot.OFFHAND, p.getInventory().getItem(i).copy());
                p.getInventory().setItem(i, ItemStack.EMPTY);
                count.merge("new shield", 1, Integer::sum);
                break;
            }
            if (a.what() != BlazeRoom.Do.FIGHT) {
                eating = false;
                count.merge("b " + a.what().name().toLowerCase(), 1, Integer::sum);
                p.setShiftKeyDown(a.sneak());
                look(a.lookX(), a.lookY(), a.lookZ());
                if (a.what() != BlazeRoom.Do.PLACE) hold(s -> s.is(Items.IRON_SWORD));
                shield(a.what() == BlazeRoom.Do.SHIELD);
                switch (a.what()) {
                    case HIT -> hit(a.target(), new Vec3(a.lookX(), a.lookY(), a.lookZ()));
                    case DOUSE -> douse(new BlockPos(a.cell()[0], a.cell()[1], a.cell()[2]));
                    case PLACE -> place(a);
                    default -> { }
                }
                move(a.goX(), a.goZ(), a.what() == BlazeRoom.Do.GO, a.jump());
                return;
            }
            BlazeFight.Act f = a.fight();
            // eating as BlazeRun does: in the cell, hidden, with nothing better to do; once begun to the end
            if (p.getFoodData().getFoodLevel() < 18 && (eating || f.what() == BlazeFight.Do.WAIT && !f.sneak())) {
                if (!eating) { p.stopUsingItem(); eating = true; }
                p.setShiftKeyDown(false);
                if (hold(s -> s.is(Items.COOKED_BEEF))) {
                    if (!p.isUsingItem()) { p.startUsingItem(InteractionHand.MAIN_HAND); count.merge("meals", 1, Integer::sum); }
                    move(0, 0, false, false);
                    return;
                }
            }
            if (eating) { p.stopUsingItem(); eating = false; }
            last = f.what() + (f.sneak() ? " sneaking at " : " at ") + f.target();
            count.merge("f " + f.what().name().toLowerCase(), 1, Integer::sum);
            hold(s -> s.is(Items.IRON_SWORD));
            p.setShiftKeyDown(f.sneak());
            look(f.lookX(), f.lookY(), f.lookZ());
            shield(f.what() == BlazeFight.Do.SHIELD);
            move(f.goX(), f.goZ(), f.what() == BlazeFight.Do.GO, false);
            if (f.what() == BlazeFight.Do.HIT) hit(f.target(), new Vec3(f.lookX(), f.lookY(), f.lookZ()));
            else if (f.what() == BlazeFight.Do.DOUSE) douse(BlockPos.containing(f.lookX(), room.y() + 0.01, f.lookZ()));
        }

        /** Who is where in the room's frame (a, height, c), and what the bot does: for a fight that stands still. */
        String scene() {
            StringBuilder s = new StringBuilder();
            double[] me = frame(p.position());
            s.append(String.format("me %.2f %.2f %.2f hp %.0f, last %s;", me[0], me[1], me[2], p.getHealth(), last));
            for (var e : level.getAllEntities()) if (e != p && e.distanceTo(p) < 40) {
                double[] q = frame(e.position());
                if (e instanceof Blaze z) s.append(String.format(" blaze %d %.2f %.2f %.2f%s hp %.0f;", z.getId(), q[0], q[1], q[2], z.isOnFire() ? " lit" : "", z.getHealth()));
                else s.append(String.format(" %s %.2f %.2f %.2f;", e.getType().toShortString(), q[0], q[1], q[2]));
            }
            return s.toString();
        }

        double[] frame(Vec3 v) { return new double[] {(v.x - room.x()) * room.inX() + (v.z - room.z()) * room.inZ(), v.y - room.y(), (v.z - room.z()) * room.inX() - (v.x - room.x()) * room.inZ()}; }

        void douse(BlockPos q) { if (level.getBlockState(q).is(Blocks.FIRE)) level.removeBlock(q, false); }

        void hit(int id, Vec3 to) {
            if (!(level.getEntity(id) instanceof Blaze z) || !z.isAlive()) return;
            Vec3 eye = p.getEyePosition(), end = eye.add(to.subtract(eye).normalize().scale(3));
            var at = z.getBoundingBox().clip(eye, end);
            if (at.isEmpty()) count.merge("missed", 1, Integer::sum);
            else if (level.clip(new ClipContext(eye, at.get(), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p)).getType() != HitResult.Type.MISS) count.merge("wall before it", 1, Integer::sum);
            else { p.attack(z); count.merge("hits", 1, Integer::sum); if (!z.isAlive()) count.merge("kills", 1, Integer::sum); }
        }

        void place(BlazeRoom.Act a) {
            BlockPos on = new BlockPos(a.against()[0], a.against()[1], a.against()[2]), to = new BlockPos(a.cell()[0], a.cell()[1], a.cell()[2]);
            Vec3 at = new Vec3(a.lookX(), a.lookY(), a.lookZ()), eye = p.getEyePosition();
            Direction face = Direction.getApproximateNearest(to.getX() - on.getX(), to.getY() - on.getY(), to.getZ() - on.getZ());
            if (eye.distanceTo(at) > 4.5) { count.merge("place: too far", 1, Integer::sum); return; }
            if (!hold(s -> s.is(a.slab() ? Items.COBBLESTONE_SLAB : Items.COBBLESTONE))) { count.merge("place: none left", 1, Integer::sum); return; }
            // (a little into the block, so that the ray ends on its face and not before it)
            var ray = level.clip(new ClipContext(eye, at.subtract(face.getUnitVec3().scale(0.2)), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
            boolean seen = ray.getType() != HitResult.Type.MISS && ray.getBlockPos().equals(on) && ray.getDirection() == face;
            p.gameMode.useItemOn(p, level, p.getMainHandItem(), InteractionHand.MAIN_HAND, new BlockHitResult(at, face, on, false));
            BlazeRoom.Is now = is(to.getX(), to.getY(), to.getZ());
            if (now == (a.slab() ? BlazeRoom.Is.SLAB : BlazeRoom.Is.FULL)) { count.merge("placed", 1, Integer::sum); if (!seen) count.merge("placed, face not seen", 1, Integer::sum); }
            else count.merge("place: refused", 1, Integer::sum);
        }

        int rods() { return p.getInventory().countItem(Items.BLAZE_ROD); }

        String line() {
            double[] at = at();
            return String.format("%d s, cell at %d s, roof at %d s, rods %d, health %.1f, lost %.1f (%.1f before the cell), food %d, blazes met %d, %s%s", t / 20, b.closedAt() / 20, b.roofedAt() / 20, rods(), p.getHealth(), lost, lostBuilding,
                p.getFoodData().getFoodLevel(), met.size(), count, p.isAlive() ? "" : String.format(", DIED of %s at %.1f %.1f %.1f; %s", fell > 0 ? "a fall" : p.getLastDamageSource() == null ? "?" : p.getLastDamageSource().getMsgId(), at[0], at[1], at[2],
                hurts.subList(Math.max(0, hurts.size() - 12), hurts.size())));
        }
    }

    private static int runs(String name, int n, BlazeRoom.Tactics how, int lag, Difficulty d) throws Exception {
        int won = 0, died = 0, late = 0, early = 0, secs = 0, cell = 0, roof = 0, closed = 0, roofs = 0, placed = 0, hidden = 0;
        float lost = 0, first = 0;
        Map<String, Integer> causes = new TreeMap<>();
        for (int k = 0; k < n; k++) {
            Site x = new Site(how, lag, d, k % 7, 1000 + k);
            try {
                for (int kills = 0, since = 0; x.t < 24000 && x.p.isAlive() && x.rods() < 10; ) {
                    x.tick();
                    int now = x.count.getOrDefault("kills", 0);
                    if (now != kills) { kills = now; since = x.t; }
                    else if (x.b.roofedAt() >= 0 && x.t - since >= 3600 && (x.t - since) % 1200 < 8) System.out.println("STALL " + k + " " + (x.t - since) / 20 + " s: " + x.scene());
                }
                if (!x.p.isAlive()) {
                    died++;
                    if (x.b.closedAt() < 0) early++;
                    causes.merge((x.b.closedAt() < 0 ? "before the cell: " : x.b.roofedAt() < 0 ? "cell, no roof: " : "room: ") + (x.fell > 0 ? "fall" : x.p.getLastDamageSource() == null ? "?" : x.p.getLastDamageSource().getMsgId()), 1, Integer::sum);
                } else if (x.rods() >= 10) { won++; secs += x.t / 20; } else late++;
                if (x.b.closedAt() >= 0) { closed++; cell += x.b.closedAt() / 20; first += x.lostBuilding; }
                if (x.b.roofedAt() >= 0) { roofs++; roof += x.b.roofedAt() / 20; }
                lost += x.lost;
                placed += x.count.getOrDefault("placed", 0);
                hidden += x.count.getOrDefault("placed, face not seen", 0);
                if (n <= 14 || !x.p.isAlive() || x.rods() < 10 || env("MCBC_LINES", 0) > 0) System.out.println(name + " " + k + " (" + k % 7 + " there): " + x.line());
            } finally { x.end(); }
            if (k % 10 == 9) System.out.println(name + " after " + (k + 1) + ": won " + won + ", died " + died);
        }
        System.out.println(String.format("RESULT %s, lag %d, %s: won %d, died %d (%d before the cell was closed), out of time %d of %d; causes %s; to 10 rods %d s, cell closed after %d s, roof after %d s (%d runs), health lost %.1f a run, %.1f before the cell was closed; %d blocks a run, %d of them on hidden faces",
            name, lag, d.getSerializedName(), won, died, early, late, n, causes, won == 0 ? 0 : secs / won, closed == 0 ? 0 : cell / closed, roofs == 0 ? 0 : roof / roofs, roofs, lost / n, closed == 0 ? 0 : first / closed, placed / n, hidden / n));
        return won;
    }

    @Test void thePlatformIsKnownAgain() throws Exception {
        Site x = new Site(BlazeRoom.BEST, 2, Difficulty.NORMAL, 0, 1);
        try {
            var r = BlazeRoom.find(x::is, MID.getX(), MID.getY(), MID.getZ());
            assertNotNull(r);
            assertTrue(r.equals(x.room), r.toString());
        } finally { x.end(); }
    }

    /** What MCBC_ROOM_LAG, MCBC_ROOM_HARD and MCBC_ROOM_HOW (shield,hit,roof,low,raise) say; without them the bar. */
    @Test void builtUnderFireAndWon() throws Exception {
        String s = System.getenv("MCBC_ROOM_HOW");
        BlazeRoom.Tactics how = BlazeRoom.BEST;
        if (s != null) { String[] q = s.split(","); how = new BlazeRoom.Tactics(q[0].equals("1"), q[1].equals("1"), Integer.parseInt(q[2]), q[3].equals("1"), Integer.parseInt(q[4])); }
        int won = runs(s == null ? "best" : s, ROOMS, how, env("MCBC_ROOM_LAG", 2), env("MCBC_ROOM_HARD", 0) > 0 ? Difficulty.HARD : Difficulty.NORMAL);
        if (s == null && env("MCBC_ROOM_LAG", 2) == 2 && env("MCBC_ROOM_HARD", 0) == 0) assertTrue(won >= ROOMS * 0.8);
    }
}
