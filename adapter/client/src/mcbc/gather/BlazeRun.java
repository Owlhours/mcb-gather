package mcbc.gather;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import mcb.gather.BlazeFight;
import mcb.gather.BlazeRoom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Blaze;
import net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Carries out {@link BlazeFight} in the game: tells it what is in the room and does what it says with the keys, the sword in the main hand and
 * the shield in the other. Either the room stands already (see BlazeFight for its shape) and the bot starts in the cell, or it builds it first, from the
 * bridge before the steps of a fortress's spawner platform ({@link BlazeRoom}). Part of a {@link NetherRun}.
 */
final class BlazeRun {
    /** Ticks a fight may last. */
    private static final int LIMIT = 20 * 60 * 25;

    private final int want;
    private final Consumer<String> note;
    private BlazeFight fight;
    private BlazeFight.Room room;
    /** (no room stood at the start) builds it and fights in it; else null. */
    private BlazeRoom builder;
    private int placed, told;
    private int t, had, eatT, lastRods, noShieldT;
    private float lastHealth;
    private boolean eating;
    /** For the notes: ticks per thing done, hits given and refused by the ray, the health lost and by what was last seen near. */
    private final Map<String, Integer> count = new HashMap<>();
    private final Set<Integer> seen = new HashSet<>(), hit = new HashSet<>(), shots = new HashSet<>();
    /** How long it has been standing upright in the cell. */
    private int hiddenT;
    private double lost;

    BlazeRun(int want, Consumer<String> note) { this.want = want; this.note = note; }

    /** What is missing to start here, or null. */
    static String lacks(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (mc.level.getDifficulty() == net.minecraft.world.Difficulty.PEACEFUL) return "at peaceful there are no blazes";
        BlockPos far = find(mc, 16);
        if (far == null) return "no blaze spawner within 16 blocks";
        BlazeFight.Room r = BlazeRoom.find(world(mc), far.getX(), far.getY(), far.getZ());
        if (r == null && find(mc, 6) == null) return "no blaze spawner within 6 blocks, and the one further off is not on a fortress platform as the game makes it: no room can be built there";
        if (r != null) {
            int[] n = BlazeRoom.missing(world(mc), r);
            int blocks = 0, slabs = 0;
            for (int i = 0; i < 36; i++) { ItemStack s = p.getInventory().getItem(i); if (block(s)) blocks += s.getCount(); if (slab(s)) slabs += s.getCount(); }
            // (five for the lid's hold and the way up, the rest for what goes wrong)
            if (n[0] > 0 && blocks < n[0] + 12) return "the room needs " + (n[0] + 12) + " cobblestone, there are " + blocks;
            if (slabs < n[1]) return "the room needs " + n[1] + " cobblestone slabs, there are " + slabs;
            if (!BlazeRoom.canStart(world(mc), r, p.getX(), p.getY(), p.getZ())) return "stand on the bridge in front of the steps up to the spawner, with a free way, or in the room's cell";
        }
        if (!p.getOffhandItem().is(Items.SHIELD) && GatherRun.count(p, Items.SHIELD) == 0) return "no shield";
        return sword(p) < 0 ? "no sword" : null;
    }

    /** What the room is built of: nothing that burns or falls. */
    private static boolean block(ItemStack s) { return s.is(Items.COBBLESTONE) || s.is(Items.BLACKSTONE) || s.is(Items.COBBLED_DEEPSLATE) || s.is(Items.NETHER_BRICKS); }
    private static boolean slab(ItemStack s) { return s.is(Items.COBBLESTONE_SLAB) || s.is(Items.BLACKSTONE_SLAB) || s.is(Items.COBBLED_DEEPSLATE_SLAB) || s.is(Items.NETHER_BRICK_SLAB); }

    private static BlazeRoom.World world(Minecraft mc) { return (x, y, z) -> is(mc.level, new BlockPos(x, y, z)); }

    static BlazeRoom.Is is(net.minecraft.world.level.BlockGetter level, BlockPos q) {
        var s = level.getBlockState(q);
        if (s.is(Blocks.VOID_AIR)) return BlazeRoom.Is.UNKNOWN;
        if (s.getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock) return BlazeRoom.Is.FIRE;
        if (s.getBlock() instanceof net.minecraft.world.level.block.SlabBlock && s.getValue(net.minecraft.world.level.block.SlabBlock.TYPE) == net.minecraft.world.level.block.state.properties.SlabType.TOP) return BlazeRoom.Is.SLAB;
        if (s.isAir()) return BlazeRoom.Is.AIR;
        return s.isCollisionShapeFullBlock(level, q) ? BlazeRoom.Is.FULL : BlazeRoom.Is.OTHER;
    }

    private static int sword(LocalPlayer p) {
        String[] best = {"netherite_sword", "diamond_sword", "iron_sword"};
        for (String b : best) for (int i = 0; i < 36; i++) if (GameFacts.id(p.getInventory().getItem(i).getItem()).equals(b)) return i;
        return -1;
    }

    private static BlockPos find(Minecraft mc, int far) {
        BlockPos at = mc.player.blockPosition(), best = null;
        int up = far > 6 ? 5 : 2;
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-far, -up, -far), at.offset(far, up, far)))
            if (mc.level.getBlockState(q).is(Blocks.SPAWNER) && (best == null || q.distSqr(at) < best.distSqr(at))) best = q.immutable();
        return best;
    }

    /** One tick: null while the fight goes on, "" when the rods are there, else why it ended. */
    String tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (t++ == 0) {
            BlockPos s = find(mc, 16);
            if (s == null) return "the spawner is gone";
            BlazeFight.Room found = BlazeRoom.find(world(mc), s.getX(), s.getY(), s.getZ());
            if (found != null) {
                room = found;
                builder = new BlazeRoom(room);
                int[] n = BlazeRoom.missing(world(mc), room);
                note.accept("a fortress platform, " + n[0] + " blocks and " + n[1] + " slabs of the room missing");
            } else {
                s = find(mc, 6);
                if (s == null) return "the spawner is gone";
                double dx = s.getX() + 0.5 - p.getX(), dz = s.getZ() + 0.5 - p.getZ();
                boolean x = Math.abs(dx) > Math.abs(dz);
                room = new BlazeFight.Room(s.getX() + 0.5, s.getY(), s.getZ() + 0.5, x ? (int) Math.signum(dx) : 0, x ? 0 : (int) Math.signum(dz));
            }
            fight = new BlazeFight(room);
            had = lastRods = GatherRun.count(p, Items.BLAZE_ROD);
            lastHealth = p.getHealth();
            note.accept("spawner at " + s.toShortString() + ", the bot looks " + (room.inX() != 0 ? room.inX() > 0 ? "east" : "west" : room.inZ() > 0 ? "south" : "north") + ", " + mc.level.getDifficulty().getSerializedName() + ", health " + p.getHealth());
        }
        if (p.getOffhandItem().is(Items.SHIELD)) noShieldT = 0;
        else {   // (it broke: about one a fight. The fight goes on meanwhile)
            if (++noShieldT > 40) { letGo(mc); return "no shield left"; }
            if (noShieldT % 5 == 1 && p.containerMenu == p.inventoryMenu) for (int i = 0; i < 36; i++) if (p.getInventory().getItem(i).is(Items.SHIELD)) {
                // (button 40: the other hand)
                mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, i < 9 ? i + 36 : i, 40, ContainerInput.SWAP, p);
                count.merge("new shield", 1, Integer::sum);
                break;
            }
        }
        int rods = GatherRun.count(p, Items.BLAZE_ROD) - had;
        if (rods != lastRods - had) { note.accept("rods: " + rods + " of " + want + ", health " + p.getHealth() + ", after " + t / 20 + " s"); lastRods = rods + had; }
        if (p.getHealth() < lastHealth - 0.01f) {
            lost += lastHealth - p.getHealth();
            note.accept(String.format(Locale.ROOT, "hurt %.1f, health %.1f, food %d%s%s, blazes near %d", lastHealth - p.getHealth(), p.getHealth(), p.getFoodData().getFoodLevel(),
                p.isOnFire() ? ", on fire" : "", p.getLastDamageSource() == null ? "" : ", by " + p.getLastDamageSource().getMsgId(), blazes(mc).size()));
        }
        lastHealth = p.getHealth();
        if (rods >= want) { letGo(mc); note.accept(summary()); return ""; }
        if (t > LIMIT) { letGo(mc); note.accept(summary()); return "25 minutes and " + rods + " of " + want + " rods"; }
        if (t % 1200 == 0) note.accept(summary());

        hiddenT = p.isCrouching() || Math.hypot((p.getX() - room.x()) * room.inX(), (p.getZ() - room.z()) * room.inZ()) < 3.7 ? 0 : hiddenT + 1;
        List<BlazeFight.Blaze> bs = new ArrayList<>();
        for (Blaze b : blazes(mc)) { bs.add(new BlazeFight.Blaze(b.getId(), b.getX(), b.getY(), b.getZ(), b.isOnFire())); seen.add(b.getId()); }
        List<BlazeFight.Ball> balls = new ArrayList<>();
        List<double[]> lying = new ArrayList<>(), fires = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e.distanceToSqr(p) > 24 * 24) continue;
            if (e instanceof SmallFireball f) {
                if (shots.add(f.getId())) count.merge(hiddenT > 10 ? "shot at while hidden" : "shot at", 1, Integer::sum);   // (what the whole idea rests on: hidden, none)
                // (what it moved in the last tick: its speed is only told now and then)
                Vec3 v = new Vec3(f.getX() - f.xo, f.getY() - f.yo, f.getZ() - f.zo);
                if (v.lengthSqr() < 1e-4) v = f.getDeltaMovement();
                balls.add(new BlazeFight.Ball(f.getX(), f.getY(), f.getZ(), v.x, v.y, v.z));
            } else if (e instanceof ItemEntity i && i.getItem().is(Items.BLAZE_ROD) && Math.abs(i.getX() - room.x()) < 3 && Math.abs(i.getZ() - room.z()) < 3 && Math.abs(i.getY() - room.y()) < 1.5)
                lying.add(new double[] {i.getX(), i.getY(), i.getZ()});
        }
        BlockPos mid = BlockPos.containing(room.x(), room.y() + 0.01, room.z());
        for (BlockPos q : BlockPos.betweenClosed(mid.offset(-4, 0, -4), mid.offset(4, 0, 4)))
            if (mc.level.getBlockState(q).is(Blocks.FIRE)) fires.add(new double[] {q.getX() + 0.5, q.getY(), q.getZ() + 0.5});

        BlazeFight.Me me = new BlazeFight.Me(p.getX(), p.getY(), p.getZ(), p.getHealth(), p.getAttackStrengthScale(0.5f) >= 1f);
        BlazeFight.Act a;
        if (builder == null) a = fight.tick(me, bs, balls, lying, fires);
        else {
            BlazeRoom.Act b = builder.tick(me, bs, balls, lying, fires, world(mc));
            if (told == 0 && builder.closedAt() >= 0) { told = 1; note.accept("the cell is closed after " + t / 20 + " s, " + placed + " blocks, health " + p.getHealth()); }
            if (told == 1 && builder.roofedAt() >= 0) { told = 2; note.accept("the roof is up after " + t / 20 + " s, " + placed + " blocks, health " + p.getHealth()); }
            if (b.what() != BlazeRoom.Do.FIGHT) return build(mc, b);
            a = b.fight();
        }
        mc.options.keyJump.setDown(false);
        if (eat(mc, a, balls.isEmpty())) return null;
        count.merge(a.what().name().toLowerCase(Locale.ROOT), 1, Integer::sum);
        if (sword(p) < 0) { letGo(mc); return "the sword broke"; }
        GatherRun.hold(mc, s -> GameFacts.id(s.getItem()).equals(GameFacts.id(p.getInventory().getItem(sword(p)).getItem())));
        mc.options.keyShift.setDown(a.sneak());
        Vec3 look = new Vec3(a.lookX(), a.lookY(), a.lookZ());
        // (from the height the eyes will have: the sneak key takes a tick or two)
        GatherRun.lookAt(p, look);
        go(mc, a.what() == BlazeFight.Do.GO ? new Vec3(a.goX(), p.getY(), a.goZ()) : null);
        shield(mc, a.what() == BlazeFight.Do.SHIELD);
        if (a.what() == BlazeFight.Do.HIT) strike(mc, a.target(), look);
        else if (a.what() == BlazeFight.Do.DOUSE) {
            BlockPos q = BlockPos.containing(look.x, room.y() + 0.01, look.z);
            if (mc.level.getBlockState(q).is(Blocks.FIRE)) { mc.gameMode.startDestroyBlock(q, Direction.UP); p.swing(InteractionHand.MAIN_HAND); }
        }
        return null;
    }

    /** One tick of building; null, or why it ended. */
    private String build(Minecraft mc, BlazeRoom.Act a) {
        LocalPlayer p = mc.player;
        eating = false;
        count.merge("b " + a.what().name().toLowerCase(Locale.ROOT), 1, Integer::sum);
        if (sword(p) < 0) { letGo(mc); return "the sword broke"; }
        mc.options.keyShift.setDown(a.sneak());
        Vec3 look = new Vec3(a.lookX(), a.lookY(), a.lookZ());
        GatherRun.lookAt(p, look);
        if (a.what() != BlazeRoom.Do.PLACE) GatherRun.hold(mc, s -> GameFacts.id(s.getItem()).equals(GameFacts.id(p.getInventory().getItem(sword(p)).getItem())));   // (never a block in the hand when the use key goes down for the shield)
        shield(mc, a.what() == BlazeRoom.Do.SHIELD);
        go(mc, a.what() == BlazeRoom.Do.GO ? new Vec3(a.goX(), p.getY(), a.goZ()) : null);
        mc.options.keyJump.setDown(a.jump());
        switch (a.what()) {
            case HIT -> strike(mc, a.target(), look);
            case DOUSE -> {
                BlockPos q = new BlockPos(a.cell()[0], a.cell()[1], a.cell()[2]);
                if (mc.level.getBlockState(q).is(Blocks.FIRE)) { mc.gameMode.startDestroyBlock(q, Direction.UP); p.swing(InteractionHand.MAIN_HAND); }
            }
            case PLACE -> {
                if (!GatherRun.hold(mc, a.slab() ? BlazeRun::slab : BlazeRun::block)) { letGo(mc); return "out of " + (a.slab() ? "slabs" : "blocks") + " for the room"; }
                BlockPos on = new BlockPos(a.against()[0], a.against()[1], a.against()[2]);
                Direction face = Direction.getApproximateNearest(a.cell()[0] - on.getX(), a.cell()[1] - on.getY(), a.cell()[2] - on.getZ());
                if (mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, new BlockHitResult(look, face, on, false)).consumesAction()) { p.swing(InteractionHand.MAIN_HAND); placed++; }
                else count.merge("not placed", 1, Integer::sum);
            }
            default -> { }
        }
        return null;
    }

    private static List<Blaze> blazes(Minecraft mc) {
        List<Blaze> out = new ArrayList<>();
        for (Entity e : mc.level.entitiesForRendering()) if (e instanceof Blaze b && b.isAlive() && b.distanceToSqr(mc.player) < 24 * 24) out.add(b);
        return out;
    }

    /** The hit, if a player's own click would land it: the blaze within reach along the look and no block before it. */
    private void strike(Minecraft mc, int id, Vec3 look) {
        LocalPlayer p = mc.player;
        Entity e = mc.level.getEntity(id);
        if (e == null || !e.isAlive()) return;
        Vec3 eye = p.getEyePosition(), dir = look.subtract(eye).normalize(), end = eye.add(dir.scale(p.entityInteractionRange()));
        var at = e.getBoundingBox().clip(eye, end);
        if (at.isEmpty() && !e.getBoundingBox().contains(eye)) { count.merge("missed", 1, Integer::sum); return; }
        var block = mc.level.clip(new ClipContext(eye, at.orElse(eye), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        if (block.getType() != net.minecraft.world.phys.HitResult.Type.MISS) { count.merge("wall before it", 1, Integer::sum); return; }
        mc.gameMode.attack(p, e);
        p.swing(InteractionHand.MAIN_HAND);
        hit.add(id);
        count.merge("hits", 1, Integer::sum);
    }

    private void shield(Minecraft mc, boolean up) {
        LocalPlayer p = mc.player;
        mc.options.keyUse.setDown(up);   // (held down it stays up; the game takes it down itself when the key is let go)
        if (up && !p.isUsingItem() && !p.getCooldowns().isOnCooldown(p.getOffhandItem())) mc.gameMode.useItem(p, InteractionHand.OFF_HAND);
        if (!up && p.isUsingItem()) mc.gameMode.releaseUsingItem(p);
    }

    /** By the keys towards a place whatever way it looks; null = stand. */
    private static void go(Minecraft mc, Vec3 to) {
        LocalPlayer p = mc.player;
        boolean f = false, b = false, l = false, r = false;
        if (to != null) {
            double dx = to.x - p.getX() - 2 * p.getDeltaMovement().x, dz = to.z - p.getZ() - 2 * p.getDeltaMovement().z;
            if (Math.hypot(dx, dz) > 0.08) {
                double way = Mth.wrapDegrees(Mth.atan2(dz, dx) * Mth.RAD_TO_DEG - 90 - p.getYRot());   // 0 = ahead, 90 = to the right
                f = Math.abs(way) < 67.5; b = Math.abs(way) > 112.5;
                r = way > 22.5 && way < 157.5; l = way < -22.5 && way > -157.5;
            }
        }
        mc.options.keyUp.setDown(f);
        mc.options.keyDown.setDown(b);
        mc.options.keyLeft.setDown(l);
        mc.options.keyRight.setDown(r);
    }

    /**
     * Eats when health would not come back any more (under 18 food), standing in the cell with nothing better to do; once begun it goes on, unless a
     * ball comes. True while it does. (Without this the simulated bot waits for ever in half the fights.)
     */
    private boolean eat(Minecraft mc, BlazeFight.Act a, boolean quiet) {
        LocalPlayer p = mc.player;
        int food = p.getFoodData().getFoodLevel();
        if (eating && (food >= 18 || !quiet || ++eatT > 50)) { eating = false; eatT = 0; mc.options.keyUse.setDown(false); }
        if (!eating && (food >= 18 || !quiet || a.what() != BlazeFight.Do.WAIT || a.sneak())) return false;
        if (!GatherRun.hold(mc, s -> s.has(DataComponents.FOOD) && !s.is(Items.ROTTEN_FLESH) && !s.is(Items.SPIDER_EYE))) { eating = false; return false; }
        if (!eating) { eating = true; eatT = 0; shield(mc, false); go(mc, null); mc.options.keyShift.setDown(false); count.merge("meals", 1, Integer::sum); return true; }
        mc.options.keyUse.setDown(true);
        if (!p.isUsingItem()) mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
        return true;
    }

    void letGo(Minecraft mc) {
        for (var k : new net.minecraft.client.KeyMapping[] {mc.options.keyUp, mc.options.keyDown, mc.options.keyLeft, mc.options.keyRight, mc.options.keyShift, mc.options.keyJump, mc.options.keyUse}) k.setDown(false);
        if (mc.player != null && mc.gameMode != null && mc.player.isUsingItem()) mc.gameMode.releaseUsingItem(mc.player);
    }

    /** Goes up while the fight gets anywhere: rods, blazes hit, blocks of the room put. */
    int progress() { return lastRods - had + hit.size() + placed / 5; }

    String summary() {
        return String.format(Locale.ROOT, "%d s: %d blocks put, %d of %d rods, %d blazes seen, %d hit, health lost %.1f, ticks %s", t / 20, placed, lastRods - had, want, seen.size(), hit.size(), lost, new java.util.TreeMap<>(count));
    }
}
