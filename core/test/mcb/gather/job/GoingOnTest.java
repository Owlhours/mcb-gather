package mcb.gather.job;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import mcb.gather.job.GoingOn.Found;
import mcb.gather.job.JobRecord.Seen;
import mcb.gather.job.JobRecord.Stage;
import mcb.gather.job.JobRecord.Temp;
import mcb.gather.job.Place.Box;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A person logged in while the job stood still: the job goes on from what is there. */
class GoingOnTest {
    static final String WORLD = "singleplayer:new world", OVER = "minecraft:overworld", NETHER = "minecraft:the_nether", LOG = "minecraft:oak_log", PICK = "minecraft:diamond_pickaxe",
        BREAD = "minecraft:bread", GLASS = "minecraft:glass", ME = Place.bot("Builder1");
    static final Set<String> NEEDED = Set.of(LOG, GLASS);
    @TempDir Path dir;
    WorldFile file;

    /** The blocks and containers of the game along one line; a cell without an entry is in a chunk not loaded. */
    static class Game implements GoingOn.World {
        final Map<Integer, String> blocks = new HashMap<>();
        final Map<Integer, Integer> doubles = new HashMap<>();
        final Map<Integer, Map<String, Integer>> opened = new HashMap<>();

        @Override public String block(String dimension, int x, int y, int z) { return dimension.equals(OVER) ? blocks.get(x) : null; }
        @Override public Box whole(String dimension, int x, int y, int z) { return new Box(x, 64, 0, doubles.getOrDefault(x, x), 64, 0); }
        @Override public Map<String, Integer> contents(String dimension, Box whole) { return opened.get(whole.x0()); }
    }

    final Game game = new Game();
    /** At the last look: beside the site with 37 logs, the player's pickaxe and bread, and a site chest with 64 logs at x 5. */
    final Seen then = new Seen(OVER, 0, 64, 0, Map.of(LOG, 37, PICK, 1, BREAD, 12));
    final Place chest = place(Place.CHEST, 5, 5, ME);

    static Place place(String kind, int x0, int x1, String owner) { return Place.of(kind, OVER, new Box(x0, 64, 0, x1, 64, 0), owner, null, 1000); }
    static Place supply(int x0, int x1) { return place(Place.CHEST, x0, x1, Place.PLAYER).with("use", "supply", 1000); }

    @BeforeEach void theJob() throws IOException {
        file = new WorldFile(dir, WORLD);
        Path f = dir.resolve("h");
        Files.writeString(f, "test");
        JobRecord j = JobRecord.create(dir, "a", "Builder1", WORLD, OVER, "0.9.10", Schematic.keep(f, dir), 0, 64, 0, Map.of(PICK, 1, BREAD, 12), Stage.GATHER, 300, 1000);
        j.temps(List.of(new Temp(OVER, 8, 64, 0, "minecraft:dirt"), new Temp(OVER, 9, 64, 0, "minecraft:cobblestone")), List.of(), 1000);
        j.saw(then, 1000);
        file.add(chest);
        game.blocks.putAll(Map.of(4, "minecraft:air", 5, "minecraft:chest", 6, "minecraft:air", 8, "minecraft:dirt", 9, "minecraft:cobblestone"));
        game.opened.put(5, Map.of(LOG, 64));
    }

    JobRecord job() throws IOException { return JobRecord.load(dir.resolve("job-a.tsv")).job(); }
    Found look(Seen now) throws IOException { return GoingOn.look(job(), file.read(), now, NEEDED, game, 2000); }
    static Seen bag(Map<String, Integer> bag) { return new Seen(OVER, 0, 64, 0, bag); }

    @Test void nobodyWasThere() throws IOException {
        assertEquals(new Found(false, Map.of(), Map.of(), Map.of(PICK, 1, BREAD, 12), Map.of(LOG, 101), List.of(), List.of(), List.of(), List.of()), look(then));
    }

    @Test void theBotWasMoved() throws IOException {
        assertFalse(look(new Seen(OVER, 16, 60, -16, then.bag())).moved());
        assertTrue(look(new Seen(OVER, 0, 64, 17, then.bag())).moved());
        assertTrue(look(new Seen(NETHER, 0, 64, 0, then.bag())).moved(), "the same coordinates in the Nether");
    }

    @Test void itemsWereTakenOut() throws IOException {
        Found f = look(bag(Map.of(LOG, 5, BREAD, 12)));
        assertEquals(Map.of(LOG, 32, PICK, 1), f.taken());
        assertEquals(Map.of(LOG, 69), f.forBuild(), "5 carried and 64 in the chest, not the 37 of the record");
        assertEquals(Map.of(BREAD, 12), f.players(), "he took his pickaxe back: nothing to keep for him");
    }

    @Test void addedItemsCountForTheBuild() throws IOException {
        Found f = look(bag(Map.of(LOG, 50, PICK, 2, BREAD, 12, GLASS, 64)));
        assertEquals(Map.of(LOG, 13, PICK, 1, GLASS, 64), f.added());
        assertEquals(Map.of(LOG, 114, PICK, 1, GLASS, 64), f.forBuild());
        assertEquals(Map.of(PICK, 1, BREAD, 12), f.players(), "his own ones stay his");
    }

    /** He began with 64 glass and 12 bread. The glass is built in, the bread eaten; then somebody gives more of both. */
    @Test void whatComesLaterDoesNotBecomeThePlayers() throws IOException {
        JobRecord j = JobRecord.create(dir, "b", "Builder1", WORLD, OVER, "0.9.10", job().schematic(), 0, 64, 0, Map.of(GLASS, 64, BREAD, 12), Stage.GATHER, 300, 1000);
        assertEquals(Map.of(GLASS, 64, LOG, 64), GoingOn.look(j, file.read(), bag(Map.of(GLASS, 64)), NEEDED, game, 2000).forBuild(), "of what the build needs nothing is kept back");
        j.saw(bag(Map.of(BREAD, 5)), 2000);
        Found f = GoingOn.look(j, file.read(), bag(Map.of(BREAD, 25)), NEEDED, game, 3000);
        assertEquals(Map.of(BREAD, 5), f.players());
        assertEquals(20, f.forBuild().get(BREAD));
        j.saw(bag(Map.of(BREAD, 25)), 4000);
        assertEquals(Map.of(BREAD, 5), GoingOn.look(j, file.read(), bag(Map.of(BREAD, 25)), NEEDED, game, 5000).players());
        assertEquals(Map.of(GLASS, 64, BREAD, 12), j.playerItems(), "the list of the first start stays as it was");
    }

    @Test void aChestWasEmptiedOrFilled() throws IOException {
        game.opened.put(5, Map.of());
        assertEquals(Map.of(LOG, 37), look(then).forBuild());
        game.opened.put(5, Map.of(LOG, 64, GLASS, 10));
        assertEquals(Map.of(LOG, 101, GLASS, 10), look(then).forBuild());
    }

    @Test void aChestWasBrokenOrReplaced() throws IOException {
        for (String b : List.of("minecraft:air", "minecraft:crafting_table", "minecraft:ender_chest")) {
            game.blocks.put(5, b);
            Found f = look(then);
            assertEquals(List.of(chest), f.gone(), b);
            assertEquals(Map.of(LOG, 37), f.forBuild(), b);
        }
        game.blocks.put(5, "minecraft:barrel");
        assertEquals(List.of(), look(then).gone(), "still a container");
        game.blocks.put(5, "minecraft:air");
        GoingOn.save(look(then), job(), file, then, 2000);
        assertEquals(List.of(), file.read().places());
    }

    @Test void whatThePlayerNamedIsReportedNotTakenOffTheList() throws IOException {
        file.remove(chest);
        file.add(supply(5, 5));
        game.blocks.put(5, "minecraft:air");
        Found f = look(then);
        assertEquals(1, f.gone().size());
        GoingOn.save(f, job(), file, then, 2000);
        assertEquals(1, file.read().places().size());
    }

    /** One line on each half, the bot's and the player's, and the bot's single chest that he made a double one. */
    @Test void aDoubleChestCountsOnce() throws IOException {
        file.add(supply(6, 6));
        file.add(supply(5, 6));
        game.blocks.put(6, "minecraft:chest");
        game.doubles.putAll(Map.of(5, 6, 6, 5));
        assertEquals(Map.of(LOG, 101), look(then).forBuild());
        GoingOn.save(look(then), job(), file, then, 2000);
        assertEquals(Map.of(LOG, 101), look(then).forBuild());
    }

    @Test void halfOfADoubleChestWasBrokenOrAdded() throws IOException {
        file.remove(chest);
        file.add(place(Place.CHEST, 5, 6, ME));
        game.blocks.putAll(Map.of(5, "minecraft:air", 6, "minecraft:chest"));
        game.opened.put(6, Map.of(LOG, 20));
        Found f = look(then);
        assertEquals(List.of(), f.gone());
        assertEquals(Map.of(LOG, 57), f.forBuild());
        GoingOn.save(f, job(), file, then, 2000);
        assertEquals(new Box(6, 64, 0, 6, 64, 0), file.read().places().getFirst().box());
        game.blocks.put(5, "minecraft:chest");
        game.doubles.putAll(Map.of(5, 6, 6, 5));
        GoingOn.save(look(then), job(), file, then, 3000);
        assertEquals(List.of(place(Place.CHEST, 5, 6, ME).box()), file.read().places().stream().map(Place::box).toList());
    }

    @Test void aDoubleChestBecameTwoSingleOnes() throws IOException {
        file.remove(chest);
        file.add(place(Place.CHEST, 5, 6, ME));
        game.blocks.put(6, "minecraft:chest");
        assertEquals(List.of(6), look(then).unseen().stream().map(p -> p.box().x0()).toList(), "the second is not opened yet");
        game.opened.put(6, Map.of(LOG, 10));
        assertEquals(Map.of(LOG, 111), look(then).forBuild());
        GoingOn.save(look(then), job(), file, then, 2000);
        assertEquals(List.of(5, 6), file.read().places().stream().map(p -> p.box().x1()).sorted().toList());
        assertEquals(Map.of(LOG, 111), look(then).forBuild());
        assertEquals(List.of(), look(then).changes());
    }

    /** The bag is empty at the respawn; then the bot picks up what lay there. Later it is as after any other loss. */
    @Test void afterADeathThePlayersThingsStayHisWhenTheyArePickedUp() throws IOException {
        job().restart("0.9.10", true, 300, RestartBudget.Limits.DEFAULT, 2000);
        GoingOn.save(look(bag(Map.of())), job(), file, bag(Map.of()), 3000);
        assertEquals(Map.of(PICK, 1, BREAD, 12), look(then).players());
        GoingOn.save(look(bag(Map.of())), job(), file, bag(Map.of()), 2000 + JobRecord.DROPPED_MS);
        assertEquals(Map.of(), look(then).players());
    }

    @Test void whatCantBeSeenIsNeitherThereNorGone() throws IOException {
        game.opened.clear();
        assertEquals(List.of(chest), look(then).unseen(), "not opened yet");
        assertEquals(Map.of(LOG, 37), look(then).forBuild(), "nothing in it is counted on");
        game.blocks.clear();
        Found f = look(then);
        assertEquals(List.of(chest), f.unseen(), "not loaded");
        assertEquals(List.of(), f.gone());
        assertEquals(List.of(), f.changes());
        assertEquals(List.of(), f.tempsGone());
    }

    /** At the edge of what is loaded: the half that can be seen is gone, the other may stand. */
    @Test void aHalfNotLoadedMayStillBeThere() throws IOException {
        file.remove(chest);
        file.add(place(Place.CHEST, 5, 6, ME));
        game.blocks.put(5, "minecraft:air");
        game.blocks.remove(6);
        assertEquals(List.of(), look(then).gone());
        assertEquals(1, look(then).unseen().size());
    }

    @Test void anEmptiedFurnaceHasNoLoadAnyMore() throws IOException {
        Place furnace = place(Place.FURNACE, 4, 4, ME).with("load", "minecraft:raw_iron 64", 1000).with("fuel", "minecraft:coal 8", 1000).with("note", "by the door", 1000);
        file.add(furnace);
        game.blocks.put(4, "minecraft:furnace");
        assertEquals(List.of(furnace), look(then).unseen());
        game.opened.put(4, Map.of("minecraft:iron_ingot", 3));
        assertEquals(3, look(then).forBuild().get("minecraft:iron_ingot"));
        assertEquals(List.of(), look(then).changes());
        game.opened.put(4, Map.of());
        GoingOn.save(look(then), job(), file, then, 2000);
        assertEquals(Map.of("note", "by the door"), file.read().place(furnace.id()).more());
    }

    @Test void aTemporaryBlockThatIsSomethingElseNowIsNotTheBotsToTakeAway() throws IOException {
        game.blocks.put(8, "minecraft:grass_block");
        assertEquals(List.of(), look(then).tempsGone(), "dirt that grass grew on is still its pillar");
        game.blocks.put(8, "minecraft:air");
        game.blocks.put(9, "minecraft:gold_block");
        Found f = look(then);
        assertEquals(2, f.tempsGone().size());
        GoingOn.save(f, job(), file, then, 2000);
        assertEquals(List.of(), job().temps());
    }

    @Test void onlyTheBotsOwnAndTheSupplyChestsAreLookedAt() throws IOException {
        // (no tool, gear or valuable is kept back)
        Map<String, Integer> all = Map.of(PICK, 1, "minecraft:netherite_chestplate", 1, "minecraft:diamond", 9, "minecraft:elytra", 1);
        Place partners = place(Place.CHEST, 22, 22, Place.bot("Builder2")).with("use", "supply", 1000);
        for (Place p : List.of(place(Place.CHEST, 20, 20, Place.PLAYER), supply(21, 21), partners)) {
            file.add(p);
            game.blocks.put(p.box().x0(), "minecraft:chest");
            game.opened.put(p.box().x0(), all);
        }
        Found f = look(then);
        for (var e : all.entrySet()) assertEquals(e.getValue(), f.forBuild().get(e.getKey()), e.getKey());
        assertEquals(Map.of(PICK, 1, BREAD, 12), f.players(), "only what he carried at the start");
    }

    @Test void theRecordsAreBroughtUpToDate() throws IOException {
        Seen now = new Seen(NETHER, 7, 70, 7, Map.of(LOG, 5));
        GoingOn.save(look(now), job(), file, now, 2000);
        assertEquals(now, job().seen());
        Found again = look(now);
        assertFalse(again.moved());
        assertEquals(Map.of(), again.taken());
    }

    @Test void whatAnotherBotWroteInTheMeantimeStays() throws IOException {
        game.blocks.put(5, "minecraft:air");
        Found f = look(then);
        Place newer = chest.with("note", "put up again by Builder2", 1500);
        file.replace(chest, newer);
        GoingOn.save(f, job(), file, then, 2000);
        assertEquals(List.of(newer), file.read().places());
    }

    @Test void withoutAnEarlierLookNothingIsCalledAddedOrTaken() throws IOException {
        JobRecord j = JobRecord.create(dir, "b", "Builder1", WORLD, OVER, "0.9.10", job().schematic(), 0, 64, 0, Map.of(), Stage.GATHER, 300, 1000);
        Found f = GoingOn.look(j, file.read(), then, NEEDED, game, 2000);
        assertFalse(f.moved());
        assertEquals(Map.of(), f.added());
        assertEquals(Map.of(), f.taken());
    }
}
