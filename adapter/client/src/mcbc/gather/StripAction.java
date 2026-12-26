package mcbc.gather;

import mcb.gather.Step;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/**
 * Stripping, one item at a time: put the plain block down on a safe spot ({@link StripYard#spot}), use an axe on it,
 * break it, pick it up. With {@code step} null it only takes back a block left standing by an interrupted step.
 */
final class StripAction extends GatherRun.Action {
    /** Ticks for a pick-up before the drop is given up. */
    static final int PICKUP_TICKS = 200;
    /** Ticks with no safe spot before the step fails; it walks 8 blocks another way every 100. */
    static final int SPOT_TICKS = 900;

    private final GatherRun run;
    private final Step.Strip step;
    private final Item from, to;
    private final Block fromBlock, toBlock;
    private String sub = "spot", failed;
    private BlockPos spot;
    private int wait, tries, cycles, before, spotT, breakT;
    private boolean recovering;

    StripAction(GatherRun run, Step.Strip step) {
        this.run = run;
        this.step = step;
        this.from = step == null ? null : GameFacts.item(step.from());
        this.to = step == null ? null : GameFacts.item(step.recipe().output());
        this.fromBlock = step == null ? null : GameFacts.block(step.from());
        this.toBlock = step == null ? null : GameFacts.block(step.recipe().output());
        if (StripYard.placed != null) { sub = "break"; recovering = true; }
    }

    @Override String tick(Minecraft mc) {
        LocalPlayer p = mc.player;
        t++;
        switch (sub) {
            case "spot" -> {
                if (step == null || cycles >= step.count()) return GatherRun.OK;
                if (GatherRun.count(p, from) == 0) return cycles > 0 ? GatherRun.OK : "no " + step.from() + " carried";
                spot = StripYard.spot(mc, run);
                if (spot != null) {
                    if (spotT > 0) GatherWalk.cancel();
                    spotT = 0; wait = 0; sub = "place";
                    return null;
                }
                if (spotT % 100 == 0) {
                    int[][] ways = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};
                    int[] w = ways[(spotT / 100) % 4];
                    int far = 8 * (1 + spotT / 400);
                    GatherWalk.walkXZ(p.getBlockX() + w[0] * far, p.getBlockZ() + w[1] * far);
                }
                if (++spotT > SPOT_TICKS) return "no safe spot to strip " + step.from() + " at";
                return null;
            }
            case "place" -> {
                if (!GatherRun.hold(mc, s -> s.is(from))) return "could not take " + step.from() + " in hand";
                if (wait++ < 3) return null;
                before = GatherRun.count(p, to);
                StripYard.placing(mc, spot, fromBlock, toBlock);
                GatherRun.useOn(mc, spot.below(), Direction.UP);
                wait = 0; sub = "placed";
                return null;
            }
            case "placed" -> {
                if (++wait < 5) return null;
                if (mc.level.getBlockState(spot).is(fromBlock)) { wait = 0; tries = 0; breakT = 0; sub = "strip"; return null; }
                // (not there, or taken back by the server)
                StripYard.placed = null;
                run.badSpots.add(spot);
                if (++tries >= 5) return "could not put " + step.from() + " down to strip it";
                sub = "spot";
                return null;
            }
            case "strip" -> {
                if (!StripYard.standing(mc)) { sub = "spot"; return null; }
                if (mc.level.getBlockState(spot).is(toBlock)) { wait = 0; breakT = 0; sub = "break"; return null; }
                if (!StripYard.inReach(p, spot)) {   // (hit, or pushed: back to it)
                    if (breakT++ % 40 == 0) GatherWalk.walkNear(spot, 2);
                    if (breakT > 20 * 60) { failed = "pushed away from the block to strip"; breakT = 0; sub = "break"; }
                    return null;
                }
                if (breakT > 0) { GatherWalk.cancel(); breakT = 0; }
                if (!GatherRun.hold(mc, s -> s.is(ItemTags.AXES))) { failed = "no axe in hand to strip with"; sub = "break"; return null; }
                if (wait++ % 10 != 3) return null;
                if (++tries > 5) { failed = "the axe did not strip " + step.from(); sub = "break"; return null; }
                GatherRun.useOn(mc, spot, GatherRun.facing(p, spot));
                return null;
            }
            case "break" -> {
                if (!StripYard.standing(mc)) {
                    GatherWalk.cancel();
                    if (recovering) { recovering = false; sub = "spot"; return step == null ? GatherRun.OK : null; }
                    wait = 0; sub = "pickup";
                    return null;
                }
                spot = StripYard.placed;
                if (StripYard.inReach(p, spot)) {
                    if (breakT > 0) GatherWalk.cancel();
                    breakT = 0;
                    StripYard.breakIt(mc);
                } else if (breakT++ % 40 == 0) GatherWalk.walkNear(spot, 2);
                if (breakT > 20 * 120) return "could not get back to the block put down for stripping at " + spot.toShortString();
                return null;
            }
            case "pickup" -> {
                if (failed != null) return failed;
                boolean got = GatherRun.count(p, to) > before;
                if (!got && ++wait < PICKUP_TICKS) {
                    if (wait > 15 && wait % 20 == 16) {
                        ItemEntity near = null;
                        for (ItemEntity e : mc.level.getEntitiesOfClass(ItemEntity.class, p.getBoundingBox().inflate(8, 4, 8)))
                            if (e.getItem().is(to) && (near == null || e.distanceToSqr(p) < near.distanceToSqr(p))) near = e;
                        GatherWalk.walkNear(near == null ? spot : near.blockPosition(), 0);
                    }
                    return null;
                }
                if (!got) run.note("  the stripped " + step.from() + " was not picked up");
                GatherWalk.cancel();
                cycles++; tries = 0; sub = "spot";
                return null;
            }
            default -> { return GatherRun.OK; }
        }
    }

    @Override void stop(Minecraft mc) { GatherWalk.cancel(); }

    /** Nothing placed by Baritone while it walks to a spot or a drop: only the one block, by hand. */
    @Override boolean placeOk() { return false; }

    @Override public String toString() { return step == null ? "taking back the block put down for stripping" : "stripping " + step.count() + " " + step.from(); }
}
