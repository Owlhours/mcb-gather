package mcb.gather.recover;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import mcb.gather.Step;

/**
 * A step of a gather run that failed: what kind of failure, about which item, and in plain words what went wrong and what the player can do.
 * The run's own text ({@code text}) stays as it is, since the harness matches on it; {@link #TABLE} turns it into the rest.
 *
 * @param items  what it is about: a gather's items (every kind that would do), a station, or the item made; empty when it is about the place only
 * @param text   the run's own text, unchanged
 * @param what   what went wrong, a plain sentence
 * @param advice what the player can do about it
 */
public record Failure(Kind kind, Set<String> items, String text, String what, String advice) {
    public enum Kind {
        /** Looked for and not found, or found and not got. */
        NOT_THERE,
        /** It is there (a table, a furnace, the site), and no way to it. */
        CANT_REACH,
        /** Shut in where it is: about the place, whatever the item. */
        CANT_LEAVE,
        /** No cell to put a block down. */
        NO_ROOM,
        /** No free slot or hand. */
        FULL,
        /** A tool, station or part the step needs is not carried. */
        NO_TOOL,
        /** A table, furnace or chest that does not open, closes, or does not take what goes in. */
        MENU,
        /** The recipe itself does not work in this game. */
        RECIPE,
        /** Storage does not hold, or not give, what the plan takes out of it. */
        STORAGE,
        /** Everything is gathered, and no way back to the building site. */
        WALK_HOME,
        /** The player died: the run goes on by itself, {@link Recovery.Limits#deaths} times. */
        DIED,
        /** Lava or fire again and again: the run ends. */
        DANGER,
        /** Only the player can settle it, or the player took over: the run ends. */
        PLAYER,
        /** A text the table does not know. */
        UNKNOWN
    }

    /** The kinds that are about the place or the run, not about one item. */
    static final Set<Kind> PLACE = java.util.EnumSet.of(Kind.CANT_LEAVE, Kind.WALK_HOME, Kind.DIED, Kind.DANGER, Kind.PLAYER);

    /** One line of the table: the texts it is for, the kind, the sentence and the advice ({@code $1}: the block or item in the text, {@code $2}: what the step gets). */
    public record Rule(Pattern text, Kind kind, String what, String advice) { }

    private static Rule r(String regex, Kind kind, String what, String advice) { return new Rule(Pattern.compile(regex), kind, what, advice); }

    private static final String AGAIN = "Run the same command again: what is gathered stays in your inventory and counts.";

    /** The texts of GatherRun (and of the classes it takes its texts from); the first line that matches is taken. */
    public static final List<Rule> TABLE = List.of(
        // gathering
        r("Baritone found no (\\S+) to mine", Kind.NOT_THERE, "It found no $1 it may dig near here.", "Bring $2 yourself, or start again from a place where there is some."),
        r("no (\\S+) gathered in \\d+ minutes", Kind.NOT_THERE, "It looked for $1 for minutes and got none.", "Bring $2 yourself, or start again from a place where there is some."),
        r("Baritone keeps going for the base's own blocks", Kind.NOT_THERE, "The nearest blocks of this kind belong to your base, and it leaves those alone.", "Start again further from your base, or bring the item yourself."),
        r("could not walk out of the base", Kind.CANT_LEAVE, "It found no way out of your base.", "Open a door or make a gap, or start it from outside."),
        // stations
        r("could not walk to the (crafting_table|furnace)\\b.*", Kind.CANT_REACH, "It found no way to the $1.", "Stand next to a $1 in the open, then start again."),
        r("no room to put down a (\\S+)", Kind.NO_ROOM, "There is no free spot for a $1 here.", "Start again on open, level ground."),
        r("could not place the (\\S+) \\(tried \\d+ spots\\)", Kind.NO_ROOM, "The $1 would not go down in any of the spots it tried.", "Start again on open ground; if the place is protected, go outside it."),
        r("no (crafting_table|furnace|chest) carried", Kind.NO_TOOL, "It has no $1 with it, and thought it had one.", "Put a $1 in your inventory, or run the same command again."),
        r("the (\\S+) did not open", Kind.MENU, "The $1 did not open.", "Check that nothing is in the way of the $1, then start again."),
        r("the (furnace|crafting table) closed", Kind.MENU, "The $1 was closed while it was working there.", "Leave the $1 open while it works. " + AGAIN),
        // crafting and smelting
        r("unknown recipe (\\S+)", Kind.RECIPE, "The game does not know the recipe $1.", "Make this item yourself and put it in your inventory."),
        r("can't lay out (\\S+)", Kind.RECIPE, "It can't lay out the recipe $1.", "Make this item yourself and put it in your inventory."),
        r("the game gives nothing for this craft", Kind.RECIPE, "The game gives nothing for this recipe.", "Check that you have unlocked it (gamerule limited_crafting), or make the item yourself."),
        r("short of the ingredients for (\\S+)", Kind.NO_TOOL, "It is short of the ingredients for $1.", AGAIN),
        r("ran out of an ingredient while filling the grid|could not fill the grid", Kind.MENU, "The ingredients did not go into the crafting grid.", "Close any open chest or furnace. " + AGAIN),
        r("ran out of an item while loading the furnace|could not load the furnace", Kind.MENU, "The furnace could not be filled.", "Take back what is in the furnace. " + AGAIN),
        r("the furnace ran out of fuel", Kind.MENU, "The furnace ran out of fuel before everything was smelted.", "Put some coal in your inventory. " + AGAIN),
        r("the furnace stopped smelting", Kind.MENU, "The furnace stopped before everything was smelted.", "Take back what is in the furnace. " + AGAIN),
        r("no room in the inventory for what was crafted", Kind.FULL, "Your inventory is full.", "Put away what the build does not need, then start again."),
        // storage and the chest at the site
        r("storage no longer has what the plan takes|could not take anything out of storage", Kind.STORAGE, "It could not get out of your chests what it had seen there.", "Check that the chests open and still hold it, and keep a slot free."),
        r("no room for a chest by the build site|could not put a chest down at the build site", Kind.NO_ROOM, "There is no free spot for a chest by the building site.", "Clear a spot beside the site, or put a chest there yourself."),
        r("could not walk to the build site", Kind.CANT_REACH, "It found no way to the building site.", "Go to the site yourself, then start again there."),
        r("can't get to it (\\(walked \\d+ s\\)|without digging)", Kind.CANT_REACH, "It found no way to a chest.", "Clear the way to it, or take out what the build needs yourself."),
        r("no free hand to open it with", Kind.FULL, "It has no empty slot or tool to open a chest with.", "Keep one slot of your hotbar free."),
        r("it is gone", Kind.STORAGE, "A chest it had seen is gone.", AGAIN),
        r("it does not open.*", Kind.MENU, "A chest does not open.", "Take away the block on top of it."),
        // the end
        r("could not walk back to where it started.*", Kind.WALK_HOME, "Everything is gathered, but it found no way back to the building site.", "Walk to the site yourself and run the same command again: it builds with what you carry."),
        r("gathered everything, but the build did not start: .*", Kind.PLAYER, "Everything is gathered, but the build did not start.", "The rest of the message says why. Settle that and run the same command again."),
        r("has everything it can get, but can't get .*", Kind.PLAYER, "It has everything it can get; the rest it can't.", "Bring the rest yourself, or put it in a supply chest."),
        r("the player died", Kind.DIED, "You died.", "Fetch your things, then run the same command again."),
        r("lava or fire next to the bot .*", Kind.DANGER, "It kept running into lava or fire and stopped before you died.", "Start again from another place, away from the lava."),
        r("you pressed .*|a screen was opened .*", Kind.PLAYER, "You took over.", "Run the same command again to go on."),
        r("left the world", Kind.PLAYER, "You left the world.", "Run the same command again when you are back."),
        r("gathering needs Baritone.*", Kind.PLAYER, "It needs the mod Baritone to walk and dig.", "Install Baritone."),
        r("gathering reads the recipes from the game's own server.*", Kind.PLAYER, "Gathering works in singleplayer worlds only for now.", "Bring what the build needs yourself."),
        r("switch to survival first", Kind.PLAYER, "Gathering works in survival only.", "Switch to survival first."));

    /** What {@code text} says of the step (null: none, a walk or a chest at the site); a text the table does not know is {@link Kind#UNKNOWN}. */
    public static Failure of(String text, Step step) {
        for (Rule r : TABLE) {
            Matcher m = r.text.matcher(text);
            if (!m.matches()) continue;
            String of = null;
            for (int i = 1; i <= m.groupCount(); i++) if (m.group(i) != null) of = m.group(i);
            return new Failure(r.kind, about(r.kind, step, of), text, fill(r.what, of, step), fill(r.advice, of, step));
        }
        return new Failure(Kind.UNKNOWN, about(Kind.UNKNOWN, step, null), text, "Something it does not know went wrong: " + text, AGAIN + " If it stops the same way, send the log.");
    }

    private static String fill(String s, String of, Step step) {
        if (of == null) return s;
        String block = name(new TreeSet<>(List.of(of.split("/")))), item = step instanceof Step.Gather ? name(items(step)) : block;
        return s.replace("no $1", "no " + block.replace("any ", "")).replace("$1", block).replace("$2", item);
    }

    /** "oak log", "sand or red sand"; "any log" for more kinds than one with the same ending. */
    static String name(Set<String> ids) {
        String end = null;
        for (String i : ids) { String e = i.substring(i.lastIndexOf('_') + 1); end = end == null || end.equals(e) ? e : ""; }
        if (ids.size() > 2 && !end.isEmpty()) return "any " + end;
        return String.join(" or ", ids.stream().sorted(java.util.Comparator.comparing(String::length).thenComparing(x -> x)).toList()).replace('_', ' ');
    }

    private static Set<String> about(Kind kind, Step step, String of) {
        switch (kind) {
            case CANT_LEAVE, WALK_HOME, DIED, DANGER, PLAYER: return Set.of();
            // (the table that can't be reached is the same trouble for whatever is made there next)
            case CANT_REACH, NO_ROOM: if (of != null) return Set.of(of); break;
            default:
        }
        return items(step);
    }

    /** What a step gets: the kinds that would do for a gather, else the one item. */
    public static Set<String> items(Step step) {
        return switch (step) {
            case null -> Set.of();
            case Step.Gather g -> new TreeSet<>(g.anyOf());
            case Step.Hunt h -> Set.of(h.item());
            case Step.Strip sp -> Set.of(sp.recipe().output());
            case Step.Craft c -> Set.of(c.recipe().output());
            case Step.Smelt s -> Set.of(s.recipe().output());
            case Step.Harden h -> Set.of(h.recipe().output());
            case Step.Take t -> Set.of(t.item());
            case Step.Fill f -> Set.of(f.item());
            case Step.Obsidian o -> Set.of(mcb.gather.Planner.OBSIDIAN);
            case Step.Trip t -> new TreeSet<>(t.items().keySet());
        };
    }
}
