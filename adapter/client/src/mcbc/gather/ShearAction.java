package mcbc.gather;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import mcb.gather.Cell;
import mcb.gather.HuntTravel;
import mcb.gather.Penned;
import mcb.gather.Step;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A {@link Step.Hunt}: shears sheep until enough wool of the colour is carried. The nearest loaded adult sheep of that
 * colour with its wool on is walked to and right-clicked with the shears, and the dropped wool is picked up; a shorn
 * sheep is bare for minutes, so the next one is taken. A sheep that is somebody's is left alone: named, leashed, shut
 * in ({@link Penned}) or in the base. With no usable sheep loaded it travels: to the seed map's plains and meadows
 * ({@link SeedMap}), then outwards in a square spiral. It never attacks (only the use click is sent), and places no
 * blocks on the way ({@link #placeOk}), so it leaves no scaffolding.
 */
final class ShearAction extends GatherRun.Action {
    /** Sheep are looked for this far sideways (and half that up and down); wool drops this far. */
    private static final int RADIUS = 64, DROP_R = 16;
    /** Minutes without a new item: with no usable sheep to go to; with one (or a drop) to go to. */
    private static final int SEARCH_MIN = 10, NO_GAIN_MIN = 3;
    /** Seconds without getting nearer: to a sheep (it is left), to a place (the next one); and one dropped item. */
    private static final int SHEEP_STALL_S = 20, PLACE_STALL_S = 30, DROP_S = 15;
    /** How far the seed map is asked, and the spacing of the spiral walked when it has nothing (left). */
    private static final int SEED_R = 2048, LEG = 96;
    /** Seconds it climbs towards the surface at most before it travels as it is ({@link HuntTravel}). */
    private static final int CLIMB_S = 90;
    /** The seed map's key for the biomes with sheep (see {@link SeedMap#grows}). */
    private static final List<String> SHEEP = List.of("sheep");

    /** Where it has looked, and what it gave up on: kept per run, so a retried step goes on rather than over again. */
    private static final class Search {
        CompletableFuture<List<SeedMap.Spot>> query;
        List<SeedMap.Spot> spots;
        int spot, legs, x, z;
        boolean spiral;
        BlockPos waypoint;
        /** Entity id -> not looked at again before this time (ms). */
        final Map<Integer, Long> skip = new HashMap<>();
    }

    private static final Map<GatherRun, Search> SEARCHES = new WeakHashMap<>();

    private final GatherRun run;
    private final Step.Hunt h;
    private final Search search;
    private Item item;
    private String colour;
    private List<String> tool;
    private int start, target, best;
    private boolean begun;
    private int searchT, huntT;

    private Sheep sheep;
    private int uses, nextUse, holdWait, dropWait, nextScan;
    private ItemEntity drop;
    private int dropT;

    /** Where the walker was last sent, and when; null when this action has it standing. */
    private BlockPos aim;
    private int aimT;
    /** The nearest it has come to the sheep or waypoint it is going to, and when. */
    private double closest;
    private int closestT;
    private boolean sheepBeside;
    /** The climb to the surface before it travels, and whether one is under way. */
    private final HuntTravel route = new HuntTravel(20 * CLIMB_S, 20 * PLACE_STALL_S);
    private boolean climbing;
    /** Why there is no use in trying again: the run gives the item up and goes on with the rest. */
    String giveUp;

    ShearAction(GatherRun run, Step.Hunt h) {
        this.run = run;
        this.h = h;
        this.search = SEARCHES.computeIfAbsent(run, k -> new Search());
    }

    @Override String tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (!begun) {
            item = GameFacts.item(h.item());
            tool = List.of(h.tool());
            if (!"sheep".equals(h.entity()) || !h.item().endsWith("_wool") || item == Items.AIR) return "cannot hunt " + h.entity() + " for " + h.item();
            colour = h.item().substring(0, h.item().length() - "_wool".length());
            if (!GatherRun.carriesAny(p, tool)) return "no " + h.tool() + " carried for " + h.item();
            start = GatherRun.count(p, item);
            target = start + h.count();
            best = start;
            begun = true;
        }
        t++;
        int now = GatherRun.count(p, item);
        if (now > best) { best = now; searchT = 0; huntT = 0; }
        boolean gained = now > start;
        if (now >= target) return end(GatherRun.OK);
        if (!GatherRun.carriesAny(p, tool)) {
            run.note("  no " + h.tool() + " left (it broke): the plan makes one, then goes on with " + h.item());
            return end(GatherRun.OK);
        }
        if (Chests.room(p, item) == 0) return end(gained ? GatherRun.OK : "no free inventory slot for " + h.item());

        sheepBeside = !mc.level.getEntitiesOfClass(Sheep.class, p.getBoundingBox().inflate(6)).isEmpty();

        // the sheep it clicked has lost its wool: give the drops a moment to appear
        if (sheep != null && uses > 0 && sheep.isSheared()) {
            run.note("  shorn a sheep at " + sheep.blockPosition().toShortString() + " (" + (now - start) + " of " + h.count() + " " + h.item() + " so far)");
            forget();
            halt();
            dropWait = 20;
        }

        if (collect(mc)) { route.interrupt(); huntT++; }
        else if (dropWait > 0) { dropWait--; huntT++; }
        else {
            pick(mc);
            if (sheep != null) { route.interrupt(); shear(mc); huntT++; }
            else if (!HuntTravel.sheepIn(mc.level.dimension().identifier().toString())) return gained ? end(GatherRun.OK) : giveUp("no sheep outside the overworld");
            else { travel(mc); searchT++; }
        }

        // (also after some wool: as "ok" the next round searched all over again, 25 minutes and more for one sheep and twelve wool; what is shorn is kept)
        if (searchT > 20 * 60 * SEARCH_MIN) return giveUp("no " + (gained ? "more " : "") + "sheep found in " + SEARCH_MIN + " minutes");
        if (huntT > 20 * 60 * NO_GAIN_MIN) return gained ? end(GatherRun.OK) : giveUp("no sheep could be shorn in " + NO_GAIN_MIN + " minutes");
        return null;
    }

    private String giveUp(String why) {
        giveUp = why;
        return end(why);
    }

    String item() { return h.item(); }

    // ------------------------------------------------------------------------------------------------------- drops

    /** Walks onto the nearest dropped wool near by; false when there is none. */
    private boolean collect(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (drop == null || !drop.isAlive() || t % 10 == 0) {
            ItemEntity next = null;
            double bd = Double.MAX_VALUE;
            for (ItemEntity e : mc.level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(DROP_R, DROP_R / 2.0, DROP_R),
                    e -> e.isAlive() && e.getItem().is(item) && !skipped(e) && !inBase(e))) {
                double d = e.distanceToSqr(p);
                if (d < bd) { bd = d; next = e; }
            }
            if (next != drop) {
                if (next == null) halt();   // (picked up: the next walk is asked for afresh)
                drop = next;
                dropT = 0;
            }
        }
        if (drop == null) return false;
        if (++dropT > 20 * DROP_S) {
            skip(drop, 30);
            drop = null;
            halt();
            return false;
        }
        // (shorn wool starts a block above the sheep's feet: a drop still in the air is walked near, its landing cell then asked for)
        walk(drop.blockPosition(), drop.onGround() || drop.isInWater() ? 0 : 1);
        closestT = t;   // (the walk to a sheep or a place is not stalled meanwhile)
        return true;
    }

    // ------------------------------------------------------------------------------------------------------- sheep

    private boolean usable(Sheep s) {
        return s.isAlive() && !s.isBaby() && !s.isSheared() && s.getColor().getName().equals(colour) && !skipped(s)
            && !s.hasCustomName() && !s.isLeashed() && !inBase(s);
    }

    /** What is looked at only for the sheep it would take: shut in, or lava or fire beside it. */
    private boolean leftAlone(Minecraft mc, Sheep s) {
        BlockPos at = s.blockPosition();
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-2, -1, -2), at.offset(2, 2, 2))) {
            BlockState b = mc.level.getBlockState(q);
            if (b.getFluidState().is(FluidTags.LAVA) || b.getBlock() instanceof BaseFireBlock) return true;
        }
        BlockPos feet = BlockPos.containing(s.getX(), s.getY() + 0.5, s.getZ());   // (on a path or a slab: the cell above it)
        return Penned.penned(world(mc), new Cell(feet.getX(), feet.getY(), feet.getZ()));
    }

    private static Penned.World world(Minecraft mc) {
        BlockPos.MutableBlockPos q = new BlockPos.MutableBlockPos();
        return new Penned.World() {
            @Override public boolean solid(int x, int y, int z) {
                BlockState s = mc.level.getBlockState(q.set(x, y, z));
                return !barrier(s) && !s.getCollisionShape(mc.level, q).isEmpty();
            }
            @Override public boolean barrier(int x, int y, int z) { return barrier(mc.level.getBlockState(q.set(x, y, z))); }
            private boolean barrier(BlockState s) {
                return s.is(BlockTags.FENCES) || s.is(BlockTags.WALLS) || s.getBlock() instanceof FenceGateBlock;
            }
        };
    }

    /** Keeps the sheep it is after while that one is usable; else takes the nearest usable one (looked for twice a second). */
    private void pick(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (sheep != null && (!usable(sheep) || p.distanceTo(sheep) > RADIUS + 16)) { forget(); halt(); }
        if (sheep != null || t < nextScan) return;
        nextScan = t + 10;
        List<Sheep> near = new ArrayList<>(mc.level.getEntitiesOfClass(Sheep.class, p.getBoundingBox().inflate(RADIUS, RADIUS / 2.0, RADIUS), this::usable));
        near.sort((a, b) -> Double.compare(a.distanceToSqr(p), b.distanceToSqr(p)));
        for (Sheep s : near) {
            if (!leftAlone(mc, s)) { sheep = s; break; }
            run.note("  the sheep at " + s.blockPosition().toShortString() + " is shut in or beside lava; leaving it");
            skip(s, 600);
        }
        if (sheep == null) return;
        halt();   // (a walk towards a biome ends here)
        closest = Double.MAX_VALUE;
        closestT = t;
        run.phase = toString();
    }

    private void shear(Minecraft mc) {
        LocalPlayer p = mc.player;
        double d = p.distanceTo(sheep);
        if (d < closest - 1) { closest = d; closestT = t; }
        if (t - closestT > 20 * SHEEP_STALL_S || uses > 4) {
            run.note("  " + (uses > 4 ? "the sheep at " + sheep.blockPosition().toShortString() + " does not shear" : "can't get to the sheep at " + sheep.blockPosition().toShortString()) + "; leaving it");
            skip(sheep, 600);   // (it stays in view: not tried again within this step's time)
            forget();
            halt();
            return;
        }
        // in the game's own reach (a little inside it: the sheep moves) and in sight
        if (!p.isWithinEntityInteractionRange(sheep, -0.3) || !p.hasLineOfSight(sheep)) {
            holdWait = 0;
            walk(sheep.blockPosition(), d > 4 ? 1 : 0);
            return;
        }
        halt();
        Item shears = GameFacts.item(h.tool());
        boolean inHand = p.getInventory().getSelectedItem().is(shears);
        if (!GatherRun.hold(mc, s -> s.is(shears))) return;   // (no shears to hand: the stall runs on)
        closestT = t;   // (in reach with the shears: the count of clicks decides from here)
        if (!inHand) holdWait = 0;
        Vec3 mid = sheep.getBoundingBox().getCenter();
        GatherRun.lookAt(p, mid);
        if (holdWait++ < 2 || t < nextUse) return;
        // what a right click on the sheep does (Minecraft.startUseItem)
        InteractionResult r = mc.gameMode.interact(p, sheep, new EntityHitResult(sheep, mid), InteractionHand.MAIN_HAND);
        if (r instanceof InteractionResult.Success ok && ok.swingSource() == InteractionResult.SwingSource.CLIENT) p.swing(InteractionHand.MAIN_HAND);
        uses++;
        nextUse = t + 15;
    }

    private void forget() {
        sheep = null;
        uses = 0;
        holdWait = 0;
        nextScan = 0;
    }

    // ------------------------------------------------------------------------------------------------------ travel

    /** With no usable sheep loaded: on to the next place (the seed map's, then the spiral's). */
    private void travel(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (search.spots == null) {
            if (search.query == null) {
                try {
                    search.query = SeedMap.knows(mc, SHEEP) ? SeedMap.find(mc, SHEEP, p.getBlockX(), p.getBlockZ(), SEED_R) : CompletableFuture.completedFuture(List.of());
                } catch (RuntimeException e) {
                    run.note("  seed map failed: " + e);
                    search.query = CompletableFuture.completedFuture(List.of());
                }
            }
            if (!search.query.isDone()) return;
            try { search.spots = search.query.join(); } catch (RuntimeException e) { run.note("  seed map failed: " + e); search.spots = new ArrayList<>(); }
            run.note("  no sheep in sight; seed map: " + (search.spots.isEmpty() ? "no place with sheep known, walking outwards" : search.spots.size() + " places, nearest " + search.spots.get(0)));
        }
        if (climb(mc)) return;
        if (search.waypoint == null) { nextWaypoint(mc); return; }
        BlockPos w = search.waypoint;
        double d = Math.hypot(p.getX() - w.getX(), p.getZ() - w.getZ());
        if (aim == null) {
            closest = d;
            closestT = t;
            run.phase = "walking to look for sheep for " + h.item();
        }
        if (d < closest - 4) { closest = d; closestT = t; }
        // arrived, or no nearer for a while
        if (d < 12 || t - closestT > 20 * PLACE_STALL_S) { search.waypoint = null; halt(); return; }
        if (aim == null || (!GatherWalk.walking() && t - aimT >= 40)) {
            GatherWalk.walkXZ(w.getX(), w.getZ());
            aim = w;
            aimT = t;
        }
    }

    /**
     * Underground (the run was mining), it goes up before it travels: a walk given only x and z may go on through the
     * rock and down into the caves, and no sheep is there (on the older base 1221-225009-r50: from y 16 to y -22, lava).
     * {@link HuntTravel} says when; false when it is to travel.
     */
    private boolean climb(Minecraft mc) {
        LocalPlayer p = mc.player;
        int top = mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, p.getBlockX(), p.getBlockZ());
        Cell to = route.climbTo(new Cell(p.getBlockX(), p.getBlockY(), p.getBlockZ()), top);
        if (to == null) {
            if (climbing) halt();   // (the walk to the column ends here)
            climbing = false;
            return false;
        }
        if (!climbing) run.note("  underground (y " + p.getBlockY() + "): up to the surface first");
        climbing = true;
        run.phase = "walking up to look for sheep for " + h.item();
        walk(new BlockPos(to.x(), to.y(), to.z()), 2);
        return true;
    }

    private void nextWaypoint(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (search.spot < search.spots.size()) {
            SeedMap.Spot s = search.spots.get(search.spot++);
            run.note("  seed map: walking to " + s + " to look for sheep");
            search.waypoint = new BlockPos(s.x(), p.getBlockY(), s.z());
        } else {
            if (!search.spiral) { search.spiral = true; search.x = p.getBlockX(); search.z = p.getBlockZ(); }
            // a square spiral: legs east, south, west, north of 1, 1, 2, 2, 3, 3 ... times LEG
            int dir = search.legs % 4, len = LEG * (search.legs / 2 + 1);
            search.legs++;
            search.x += dir == 0 ? len : dir == 2 ? -len : 0;
            search.z += dir == 1 ? len : dir == 3 ? -len : 0;
            search.waypoint = new BlockPos(search.x, p.getBlockY(), search.z);
            run.note("  walking to " + search.x + " " + search.z + " to look for sheep");
        }
        // (no walking into the base to look: its sheep are left alone)
        if (run.storage != null && run.storage.inBase(search.waypoint.getX(), search.waypoint.getZ(), 0)) search.waypoint = null;
    }

    // ------------------------------------------------------------------------------------------------------ helpers

    /** Walks to within {@code range} of {@code to} (0: onto that cell); asked again when it moved, or the walker stopped short. */
    private void walk(BlockPos to, int range) {
        if (aim == null || (aim.distSqr(to) > 2 && t - aimT >= 20) || (!GatherWalk.walking() && t - aimT >= 20)) {
            if (range == 0) GatherWalk.walkTo(to); else GatherWalk.walkNear(to, range);
            aim = to;
            aimT = t;
        }
    }

    private void halt() {
        if (aim != null) GatherWalk.cancel();
        aim = null;
    }

    private String end(String r) {
        GatherWalk.cancel();
        aim = null;
        return r;
    }

    private boolean inBase(Entity e) {
        return run.storage != null && run.storage.inBase(e.getX(), e.getZ(), 0);
    }

    private boolean skipped(Entity e) {
        Long until = search.skip.get(e.getId());
        return until != null && System.currentTimeMillis() < until;
    }

    private void skip(Entity e, int seconds) {
        search.skip.put(e.getId(), System.currentTimeMillis() + seconds * 1000L);
    }

    @Override void stop(Minecraft mc) { end(null); }

    /** (Baritone, when it does the walking, breaks with the attack click: not while a sheep is close.) */
    @Override boolean breakOk() { return !sheepBeside; }

    /** Nothing is put down while hunting: a pillar left in the hills would be the bot's scaffolding. */
    @Override boolean placeOk() { return false; }

    @Override public String toString() { return "gathering " + h.count() + " " + h.item(); }
}
