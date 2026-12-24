package mcb.gather.job;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * What a job finds when it goes on, against its record. In between a person may have logged in with the bot's account, or
 * come by: moved the bot, taken items or added some, emptied, filled or broken a chest, changed the build. So nothing is
 * planned from the record: the plan starts from the bot's place, its bag, the containers looked into now and the cells of
 * the world. The record only says where to look, what is the player's, and what to tell him.
 *
 * <p>{@link #look} changes nothing. Call it again when more of the world is loaded or another container has been opened: a
 * container that can't be seen is neither there nor gone ({@code unseen}). {@link #save} then brings the record up to date.
 *
 * <p>The build's own cells are not here, because they are not in the record: whoever broke or placed something there, the
 * count against the schematic sees it. That two bots may count the same supply chest is not settled here either: who takes
 * what is a claim, in the bulk ledger.
 */
public final class GoingOn {
    /** The world as it is now. */
    public interface World {
        /** The name of the block there, or null if its chunk is not loaded. */
        String block(String dimension, int x, int y, int z);

        /** Both cells of the double chest the block there belongs to, or that cell alone. */
        Place.Box whole(String dimension, int x, int y, int z);

        /** What is in the container there (both halves of a double chest), or null if it has not been opened since the job goes on: no older look. */
        Map<String, Integer> contents(String dimension, Place.Box whole);
    }

    /**
     * @param moved     the bot is in another dimension or more than {@link #NEAR} blocks from where it was seen last
     * @param added     carried now and not when it was seen last, by name (gathered since, or given)
     * @param taken     carried when it was seen last and not now
     * @param players   of what is carried now, the player's: what he had at the first start and the build does not need, as far as it was there all the time
     * @param forBuild  the rest of what is carried, and what is in the containers looked into: added items count
     * @param tempsGone temporary blocks of the record that are something else now: no longer the bot's to take away
     * @param gone      containers, furnaces and tables that are not there any more
     * @param unseen    those in chunks not loaded, or not looked into yet: go there before counting on them
     * @param changes   what {@link #save} does to the world file
     */
    public record Found(boolean moved, Map<String, Integer> added, Map<String, Integer> taken, Map<String, Integer> players, Map<String, Integer> forBuild,
                        List<JobRecord.Temp> tempsGone, List<Place> gone, List<Place> unseen, List<WorldFile.Change> changes) { }

    /** Further than this from where it was seen last, somebody or something moved the bot. */
    static final int NEAR = 16;
    /** Dirt becomes grass, and grass dirt, by themselves. */
    private static final Set<String> EARTH = Set.of("minecraft:dirt", "minecraft:grass_block", "minecraft:mycelium", "minecraft:podzol");

    private GoingOn() { }

    /**
     * @param places of the world file: looked at are the bot's own and the player's supply containers, not another bot's and
     *               not what else the player has
     * @param now    where the bot is and what it carries
     * @param needed the kinds the build needs: of those nothing is kept for the player
     */
    public static Found look(JobRecord job, WorldFile.State places, JobRecord.Seen now, Set<String> needed, World world, long time) {
        JobRecord.Seen then = job.seen();
        boolean moved = then != null && (!then.dimension().equals(now.dimension())
            || Math.max(Math.max(Math.abs(then.x() - now.x()), Math.abs(then.y() - now.y())), Math.abs(then.z() - now.z())) > NEAR);
        Map<String, Integer> players = new TreeMap<>();
        for (var e : job.playersNow().entrySet()) {
            int n = needed.contains(e.getKey()) ? 0 : Math.min(e.getValue(), now.bag().getOrDefault(e.getKey(), 0));
            if (n > 0) players.put(e.getKey(), n);
        }
        Map<String, Integer> forBuild = less(now.bag(), players);

        List<JobRecord.Temp> tempsGone = new ArrayList<>();
        for (JobRecord.Temp t : job.temps()) {
            String b = world.block(t.dimension(), t.x(), t.y(), t.z());
            if (b != null && !b.equals(t.block()) && !(EARTH.contains(b) && EARTH.contains(t.block()))) tempsGone.add(t);
        }

        List<Place> gone = new ArrayList<>(), unseen = new ArrayList<>();
        List<WorldFile.Change> changes = new ArrayList<>();
        Set<String> counted = new HashSet<>();
        for (Place p : places.places()) {
            if (!p.kind().equals(Place.CHEST) && !p.kind().equals(Place.FURNACE) && !p.kind().equals(Place.TABLE)) continue;
            boolean his = p.owner().equals(Place.PLAYER);
            if (his ? !"supply".equals(p.more().get("use")) : !p.owner().equals(Place.bot(job.player()))) continue;
            List<Place.Box> there = new ArrayList<>();   // (one container; two if a double chest was made two single ones)
            boolean loaded = true;
            Place.Box b = p.box();
            for (int[] c : new int[][] {{b.x0(), b.y0(), b.z0()}, {b.x1(), b.y1(), b.z1()}}) {
                String name = world.block(p.dimension(), c[0], c[1], c[2]);
                if (name == null) loaded = false;
                else if (is(p.kind(), name)) {
                    Place.Box w = world.whole(p.dimension(), c[0], c[1], c[2]);
                    if (!there.contains(w)) there.add(w);
                }
            }
            if (there.isEmpty()) {
                if (!loaded) unseen.add(p);
                else {
                    gone.add(p);
                    if (!his) changes.add(new WorldFile.Change(p, null));   // (his naming it stays: he may put it back)
                }
                continue;
            }
            if (p.kind().equals(Place.TABLE)) continue;
            for (int i = 0; i < there.size(); i++) {
                Place.Box w = there.get(i);
                Place as = loaded && !w.equals(b) ? p.at(w, time) : p;
                Map<String, Integer> c = world.contents(p.dimension(), w);
                if (c == null) unseen.add(as);
                else {
                    if (counted.add(p.dimension() + " " + w.text())) for (var e : JobRecord.items(c).entrySet()) forBuild.merge(e.getKey(), e.getValue(), Integer::sum);
                    if (p.kind().equals(Place.FURNACE) && c.isEmpty() && (p.more().containsKey("load") || p.more().containsKey("fuel"))) as = as.with("load", null, time).with("fuel", null, time);
                }
                if (as != p) changes.add(new WorldFile.Change(i == 0 ? p : null, as));
            }
        }
        Map<String, Integer> before = then == null ? now.bag() : then.bag();
        return new Found(moved, less(now.bag(), before), less(before, now.bag()), Collections.unmodifiableMap(players), Collections.unmodifiableMap(forBuild),
            List.copyOf(tempsGone), List.copyOf(gone), List.copyOf(unseen), List.copyOf(changes));
    }

    /** Brings both records up to date with what was found. A place another bot changed in the meantime stays as that bot wrote it. */
    public static void save(Found found, JobRecord job, WorldFile places, JobRecord.Seen now, long time) throws IOException {
        job.saw(now, found.tempsGone, time);
        places.apply(found.changes);
    }

    private static boolean is(String kind, String block) {
        String b = block.substring(block.indexOf(':') + 1);
        return switch (kind) {
            case Place.CHEST -> b.endsWith("chest") && !b.equals("ender_chest") || b.equals("barrel") || b.endsWith("shulker_box");
            case Place.FURNACE -> b.endsWith("furnace") || b.equals("smoker");
            default -> b.equals("crafting_table");
        };
    }

    /** a without b, by name. */
    private static Map<String, Integer> less(Map<String, Integer> a, Map<String, Integer> b) {
        Map<String, Integer> out = new TreeMap<>();
        for (var e : a.entrySet()) {
            int n = e.getValue() - b.getOrDefault(e.getKey(), 0);
            if (n > 0) out.put(e.getKey(), n);
        }
        return out;
    }
}
