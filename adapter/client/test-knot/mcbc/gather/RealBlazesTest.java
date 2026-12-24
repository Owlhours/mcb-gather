package mcbc.gather;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.authlib.GameProfile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import mcb.gather.BlazeFight;
import mcbc.TestServer;
import net.minecraft.core.BlockPos;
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
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/**
 * {@link BlazeFight} against the game's own blazes: a real server level with the spawner, the blazes, their fireballs and fires, the shield, the armour and
 * the hunger as they are; only the player's client is made up (it does what BlazeFight says, LAG ticks late both ways). So what this does not show
 * is whether the real client can carry it out ({@link BlazeRun}), and what happens before the room stands.
 */
class RealBlazesTest {
    private static final BlockPos MID = new BlockPos(8, 100, 8);
    private static final int LAG = 2;
    /** How many fights at the spawner (MCBC_FIGHTS); 5 take about 20 s. */
    private static final int FIGHTS = Integer.parseInt(System.getenv().getOrDefault("MCBC_FIGHTS", "5"));

    private static final class Fight {
        final ServerLevel level = TestServer.level();
        final ServerPlayer p;
        final BlazeFight.Room room = new BlazeFight.Room(MID.getX() + 0.5, MID.getY(), MID.getZ() + 0.5, 1, 0);
        final BlazeFight f = new BlazeFight(room);
        final ArrayDeque<BlazeFight.Act> acts = new ArrayDeque<>();
        final ArrayDeque<Object[]> views = new ArrayDeque<>();
        final Map<String, Integer> count = new TreeMap<>();
        final Set<Integer> shots = new HashSet<>();
        final Map<Integer, Double> far = new HashMap<>();
        int t, hidden, eatT;
        int lag = LAG;
        float before = 20, lost;
        String death = "";

        Fight() throws Exception {
            var server = TestServer.get();
            server.setDifficulty(Difficulty.NORMAL, true);
            var profile = new GameProfile(UUID.randomUUID(), "blazes");
            var cookie = CommonListenerCookie.createInitial(profile, false);
            p = new ServerPlayer(server, level, profile, cookie.clientInformation()) { @Override public GameType gameMode() { return GameType.SURVIVAL; } };
            var c = new Connection(PacketFlow.SERVERBOUND);
            new io.netty.channel.embedded.EmbeddedChannel(c);
            server.getPlayerList().placeNewPlayer(c, p, cookie);
            var loaded = ServerGamePacketListenerImpl.class.getDeclaredMethod("markClientLoaded");
            loaded.setAccessible(true);
            loaded.invoke(p.connection);   // (until then nothing hurts it)
            p.setGameMode(GameType.SURVIVAL);
            build();
            p.snapTo(room.x() - 4, room.y(), room.z(), -90, 0);
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            p.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            // until its chunks are loaded and tick
            var poll = net.minecraft.server.MinecraftServer.class.getDeclaredMethod("pollTaskInternal");
            poll.setAccessible(true);
            int i = 0;
            for (; i < 2000 && !(level.isPositionEntityTicking(MID) && level.isPositionEntityTicking(MID.offset(-16, 0, -16)) && level.isPositionEntityTicking(MID.offset(16, 0, 16))); i++) {
                level.tick(() -> true);
                while ((boolean) poll.invoke(server) | level.getChunkSource().pollTask()) { }
                Thread.sleep(1);
            }
            if (!level.isPositionEntityTicking(MID)) throw new IllegalStateException("the arena does not tick; runs normally " + level.tickRateManager().runsNormally() + ", spawners " + level.isSpawnerBlockEnabled());
        }

        void fill(int a, int y, int c, int a2, int y2, int c2, BlockState s) {
            for (BlockPos q : BlockPos.betweenClosed(MID.offset(a, y, c), MID.offset(a2, y2, c2))) level.setBlock(q, s, Block.UPDATE_ALL);
        }

        /** The room of blaze-room.pre. */
        void build() {
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) level.setChunkForced(x, z, true);
            fill(-10, -1, -10, 10, 8, 10, Blocks.AIR.defaultBlockState());
            fill(-6, -1, -4, 4, 3, 4, Blocks.COBBLESTONE.defaultBlockState());
            fill(-2, -1, -2, 2, -1, 2, Blocks.NETHER_BRICKS.defaultBlockState());
            fill(-2, 0, -2, 2, 1, 2, Blocks.AIR.defaultBlockState());
            fill(-2, 0, -2, -2, 0, -2, Blocks.NETHER_BRICKS.defaultBlockState());
            fill(-2, 0, 2, -2, 0, 2, Blocks.NETHER_BRICKS.defaultBlockState());
            fill(-3, 0, -1, -3, 0, 1, Blocks.AIR.defaultBlockState());
            fill(-3, 1, -1, -3, 1, 1, Blocks.COBBLESTONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
            fill(-4, 0, -1, -4, 1, 1, Blocks.AIR.defaultBlockState());
        }

        /** A tick, and the light worked out (this server does that only when asked). */
        void light() throws InterruptedException {
            level.tick(() -> true);
            while (level.getChunkSource().pollTask()) { }
            Thread.sleep(1);
        }

        /** Until the light of the open sky is out of the closed room (another thread does that). How long it took, in ticks. */
        int dark() throws InterruptedException {
            int i = 0;
            for (; i < 3000; i++) {
                int hi = 0;
                for (BlockPos q : BlockPos.betweenClosed(MID.offset(-4, 0, -2), MID.offset(2, 1, 2))) hi = Math.max(hi, level.getMaxLocalRawBrightness(q));
                if (hi == 0) return i;
                light();
            }
            return i;
        }

        void spawner() {
            level.setBlock(MID, Blocks.SPAWNER.defaultBlockState(), Block.UPDATE_ALL);
            ((SpawnerBlockEntity) level.getBlockEntity(MID)).setEntityId(EntityTypes.BLAZE, level.getRandom());
        }

        Blaze blaze(double a, double c) {
            Blaze b = new Blaze(EntityTypes.BLAZE, level);
            b.snapTo(room.x() + a, room.y(), room.z() + c, 0, 0);
            level.addFreshEntity(b);
            return b;
        }

        /** The spawner's countdown, -1 without one. */
        int delay() {
            if (!(level.getBlockEntity(MID) instanceof SpawnerBlockEntity b)) return -1;
            try {
                var d = net.minecraft.world.level.BaseSpawner.class.getDeclaredField("spawnDelay");
                d.setAccessible(true);
                return d.getInt(b.getSpawner());
            } catch (ReflectiveOperationException x) { throw new IllegalStateException(x); }
        }

        List<Entity> near() { return level.getEntities((Entity) null, new AABB(MID).inflate(12), Entity::isAlive); }

        void end() {
            for (Entity e : level.getEntities((Entity) null, new AABB(MID).inflate(150), e -> !(e instanceof ServerPlayer))) e.discard();
            TestServer.get().getPlayerList().remove(p);
        }

        /** One tick of the server and of the made-up client. */
        void tick() {
            t++;
            int delay = delay();
            level.tick(() -> true);
            // (in this server the level does not always tick a block entity set after its chunk came; then the spawner's own tick is called here, once)
            if (delay >= 0 && delay() == delay) ((SpawnerBlockEntity) level.getBlockEntity(MID)).getSpawner().serverTick(level, MID);
            p.doTick();
            if (p.getHealth() < before) lost += before - p.getHealth();
            before = p.getHealth();
            hidden = p.isCrouching() || p.getX() - room.x() > -3.7 ? 0 : hidden + 1;
            List<BlazeFight.Blaze> bs = new ArrayList<>();
            List<BlazeFight.Ball> balls = new ArrayList<>();
            List<double[]> rods = new ArrayList<>(), fires = new ArrayList<>();
            for (Entity e : near()) {
                if (e instanceof Blaze b) {
                    bs.add(new BlazeFight.Blaze(b.getId(), b.getX(), b.getY(), b.getZ(), b.isOnFire()));
                } else if (e instanceof SmallFireball b) {
                    balls.add(new BlazeFight.Ball(b.getX(), b.getY(), b.getZ(), b.getX() - b.xo, b.getY() - b.yo, b.getZ() - b.zo));
                    if (shots.add(b.getId())) count.merge(hidden > 3 ? "shot at while hidden" : "shot at", 1, Integer::sum);
                } else if (e instanceof ItemEntity i && i.getItem().is(Items.BLAZE_ROD) && Math.abs(i.getX() - room.x()) < 3 && Math.abs(i.getZ() - room.z()) < 3) rods.add(new double[] {i.getX(), i.getY(), i.getZ()});
            }
            for (BlockPos q : BlockPos.betweenClosed(MID.offset(-4, 0, -4), MID.offset(4, 0, 4))) if (level.getBlockState(q).is(Blocks.FIRE)) fires.add(new double[] {q.getX() + 0.5, q.getY(), q.getZ() + 0.5});
            views.add(new Object[] {bs, balls, rods, fires});
            if (views.size() <= lag) return;
            Object[] v = views.poll();
            @SuppressWarnings("unchecked") BlazeFight.Act now = f.tick(new BlazeFight.Me(p.getX(), p.getY(), p.getZ(), p.getHealth(), p.getAttackStrengthScale(0.5f) >= 1f),
                (List<BlazeFight.Blaze>) v[0], (List<BlazeFight.Ball>) v[1], (List<double[]>) v[2], (List<double[]>) v[3]);
            acts.add(now);
            if (acts.size() <= lag) return;
            act(acts.poll());
        }

        void act(BlazeFight.Act a) {
            if (p.getOffhandItem().isEmpty()) { p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD)); count.merge("new shield", 1, Integer::sum); }
            if (p.getFoodData().getFoodLevel() < 18 && (eatT > 0 || a.what() == BlazeFight.Do.WAIT && !a.sneak())) {   // (as BlazeRun.eat)
                p.stopUsingItem();
                p.setShiftKeyDown(false);
                if (++eatT > 34) { eatT = 0; p.getFoodData().eat(8, 0.8f); count.merge("meals", 1, Integer::sum); }
                return;
            }
            count.merge(a.what().name().toLowerCase(), 1, Integer::sum);
            p.setShiftKeyDown(a.sneak());
            Vec3 eye = p.getEyePosition();
            double dx = a.lookX() - eye.x, dy = a.lookY() - eye.y, dz = a.lookZ() - eye.z;
            p.setYRot((float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG) - 90f);
            p.setYHeadRot(p.getYRot());
            p.setXRot((float) -(Mth.atan2(dy, Math.hypot(dx, dz)) * Mth.RAD_TO_DEG));
            if (a.what() == BlazeFight.Do.SHIELD) { if (!p.isUsingItem()) p.startUsingItem(InteractionHand.OFF_HAND); } else if (p.isUsingItem()) p.stopUsingItem();
            Vec3 step = Vec3.ZERO;
            if (a.what() == BlazeFight.Do.GO) {
                double gx = a.goX() - p.getX(), gz = a.goZ() - p.getZ(), g = Math.hypot(gx, gz), s = Math.min(g, p.isCrouching() ? 0.065 : 0.21);
                if (g > 0.05) step = new Vec3(gx / g * s, 0, gz / g * s);
            }
            p.move(MoverType.SELF, step.add(0, -0.08, 0));
            if (a.what() == BlazeFight.Do.HIT && level.getEntity(a.target()) instanceof Blaze b && b.isAlive()) {
                Vec3 end = eye.add(new Vec3(dx, dy, dz).normalize().scale(3));
                var at = b.getBoundingBox().clip(eye, end);
                if (at.isEmpty()) count.merge("missed", 1, Integer::sum);
                else if (level.clip(new net.minecraft.world.level.ClipContext(eye, at.get(), net.minecraft.world.level.ClipContext.Block.OUTLINE, net.minecraft.world.level.ClipContext.Fluid.NONE, p)).getType() != net.minecraft.world.phys.HitResult.Type.MISS) count.merge("wall before it", 1, Integer::sum);
                else { p.attack(b); count.merge("hits", 1, Integer::sum); if (!b.isAlive()) count.merge("kills", 1, Integer::sum); }
            } else if (a.what() == BlazeFight.Do.DOUSE) {
                BlockPos q = BlockPos.containing(a.lookX(), room.y() + 0.01, a.lookZ());
                if (level.getBlockState(q).is(Blocks.FIRE)) level.removeBlock(q, false);
            }
        }

        String arena() {
            var tag = level.getBlockEntity(MID) == null ? "none" : level.getBlockEntity(MID).saveWithoutMetadata(level.registryAccess()).toString();
            return level.getBlockState(MID) + " " + tag + ", difficulty " + level.getDifficulty() + ", ticking " + level.isPositionEntityTicking(MID) + " blocks " + level.shouldTickBlocksAt(net.minecraft.world.level.ChunkPos.pack(MID)) + ", players " + level.players().size()
                + ", near " + level.hasNearbyAlivePlayer(room.x(), room.y(), room.z(), 16) + ", runs " + level.tickRateManager().runsNormally() + ", spawners " + level.isSpawnerBlockEnabled() + ", entities " + near().size() + ", player at " + p.position() + ", game time " + level.getGameTime();
        }

        /** Where a blaze could come into being, by each of the spawner's own checks. */
        String why() {
            int free = 0, rules = 0, clear = 0, dark = 0, lo = 15, hi = 0, n = 0;
            Blaze b = new Blaze(EntityTypes.BLAZE, level);
            for (double a = -3; a <= 3; a += 0.25) for (double c = -3; c <= 3; c += 0.25) for (int y = -1; y <= 1; y++) {
                n++;
                double px = MID.getX() + 0.5 + a, py = MID.getY() + y, pz = MID.getZ() + 0.5 + c;
                if (!level.noCollision(EntityTypes.BLAZE.getSpawnAABB(px, py, pz))) continue;
                free++;
                if (net.minecraft.world.entity.SpawnPlacements.checkSpawnRules(EntityTypes.BLAZE, level, net.minecraft.world.entity.EntitySpawnReason.SPAWNER, BlockPos.containing(px, py, pz), level.getRandom())) rules++;
                b.snapTo(px, py, pz, 0, 0);
                if (b.checkSpawnObstruction(level)) clear++;
                if (b.checkSpawnRules(level, net.minecraft.world.entity.EntitySpawnReason.SPAWNER)) dark++;
                int light = level.getMaxLocalRawBrightness(BlockPos.containing(px, py, pz));
                lo = Math.min(lo, light); hi = Math.max(hi, light);
            }
            StringBuilder sb = new StringBuilder();
            for (int x = -4; x <= 2; x++) { for (int z = -2; z <= 2; z++) for (int y = 0; y <= 1; y++) sb.append(level.getBlockState(MID.offset(x, y, z)).isAir() ? '.' : '#'); sb.append(' '); }
            return "of " + n + " places free " + free + ", rules " + rules + ", clear " + clear + ", dark enough " + dark + ", light " + lo + " to " + hi + "; cells " + sb + "; delay " + delay();
        }

        int rods() { return p.getInventory().countItem(Items.BLAZE_ROD); }

        String line() {
            return String.format("%d s, rods %d, health %.1f, lost %.1f, food %d, %s%s", t / 20, rods(), p.getHealth(), lost, p.getFoodData().getFoodLevel(), count,
                p.isAlive() ? "" : ", DIED of " + (p.getLastDamageSource() == null ? "?" : p.getLastDamageSource().getMsgId()) + " at " + p.position());
        }
    }

    /** The pull: a blaze far off in the room, the bot sneaking and standing by turns. */
    @Test void aShortSightPullsThemToTheGap() throws Exception {
        for (double[] at : new double[][] {{2, 2}, {2, -2}, {2, 0}, {0, 2}}) {
            Fight x = new Fight();
            try {
                level(x);
                Blaze b = x.blaze(at[0], at[1]);
                StringBuilder sb = new StringBuilder();
                int i = 0;
                for (; i < 3600 && b.isAlive() && x.p.isAlive(); i++) { x.tick(); if (i % 40 == 0 && i < 480) sb.append(String.format(" %.1f", b.position().distanceTo(x.p.position()))); }
                System.out.println("one blaze from " + at[0] + " " + at[1] + ": " + (b.isAlive() ? "ALIVE" : "dead") + " after " + i / 20 + " s; distance every 2 s" + sb + "; " + x.line());
                assertTrue(x.p.isAlive() && !b.isAlive());
            } finally { x.end(); }
        }
    }

    private static void level(Fight x) { x.fill(0, 0, 0, 0, 0, 0, Blocks.COBBLESTONE.defaultBlockState()); }   // (a block in the spawner's place)

    /** How many of n are won: 10 rods, alive. */
    private static int fights(String name, int n, int lag, boolean slabs) throws Exception {
        int won = 0, died = 0, late = 0, unseen = 0, secs = 0, empty = 0;
        float lost = 0;
        for (int k = 0; k < n; k++) {
            Fight x = new Fight();
            try {
                x.lag = lag;
                if (!slabs) x.fill(-3, 1, -1, -3, 1, 1, Blocks.AIR.defaultBlockState());
                assertTrue(x.dark() < 3000, "the room does not get dark");
                x.spawner();
                boolean came = false;
                while (x.t < 24000 && x.p.isAlive() && x.rods() < 10 && (came || x.t < 2400)) {
                    x.tick();
                    came = came || x.near().stream().anyMatch(e -> e instanceof Blaze);
                }
                // (that arena proves nothing and is set up again. It was the light, before dark() was waited for)
                if (!came) {
                    System.out.println(name + " " + k + ", no blaze in two minutes: " + x.why() + " | " + x.arena());
                    if (++empty > n / 2 + 1) throw new IllegalStateException("no blazes in " + empty + " arenas");
                    k--;
                    continue;
                }
                if (!x.p.isAlive()) died++; else if (x.rods() >= 10) won++; else late++;
                unseen += x.count.getOrDefault("shot at while hidden", 0);
                secs += x.t / 20;
                lost += x.lost;
                if (n <= 5 || !x.p.isAlive() || x.rods() < 10) System.out.println(name + " " + k + ": " + x.line());
            } finally { x.end(); }
        }
        System.out.println(String.format("%s: won %d, died %d, out of time %d of %d; %d s and %.1f health lost a fight, shot at while hidden %d times; %d arenas without a blaze set up again", name, won, died, late, n, secs / n, lost / n, unseen, empty));
        return won;
    }

    /** The blaze's own light rule (Monster.getWalkTargetValue): over 12 (11 in the Nether, by its ambient light) the spawner makes none. */
    @Test void aLitRoomMakesNoBlazes() throws Exception {
        Fight x = new Fight();
        try {
            x.dark();
            x.fill(-2, -1, -2, 2, -1, 2, Blocks.GLOWSTONE.defaultBlockState());
            for (int i = 0; i < 100; i++) x.light();
            x.spawner();
            for (int i = 0; i < 1200; i++) { ((SpawnerBlockEntity) x.level.getBlockEntity(MID)).getSpawner().serverTick(x.level, MID); }
            System.out.println("lit room: " + x.why());
            assertTrue(x.near().stream().noneMatch(e -> e instanceof Blaze));
        } finally { x.end(); }
    }

    @Test void tenRodsAtALiveSpawner() throws Exception { assertTrue(fights("spawner", FIGHTS, LAG, true) >= FIGHTS * 0.8); }

    @Test void withTwiceTheLag() throws Exception { assertTrue(fights("lag 4", FIGHTS, 4, true) >= FIGHTS * 0.6); }

    /** The slabs do it: without them the blazes see the bot standing, too. */
    @Test void withoutTheSlabsItIsLost() throws Exception { assertTrue(fights("no slabs", Math.min(FIGHTS, 10), LAG, false) <= Math.min(FIGHTS, 10) * 0.4); }
}
