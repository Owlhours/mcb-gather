package mcbc.gather;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Properties;
import mcb.gather.Farm;
import mcbc.McbcMod;
import mcbc.tactical.TacticalWorldResolver;
import mcbc.tactical.model.WorldRef;
import net.minecraft.client.Minecraft;

/**
 * The named farms, in {@code config/mcb-client-farms.properties}, per world or server and dimension: one line per farm,
 * {@code name|dimension|world = kind x0 y0 z0 x1 y1 z1}. Game thread.
 */
public final class FarmStore {
    private FarmStore() { }

    private static final Properties ALL = new Properties();
    private static Path file;
    /** Why the file was not read: it is then not written over either. */
    private static String unreadable;

    public static void load(Path configDir) {
        file = configDir.resolve("mcb-client-farms.properties");
        ALL.clear();
        unreadable = null;
        try (Reader r = Files.newBufferedReader(file)) {
            ALL.load(r);
        } catch (NoSuchFileException e) {
            // none yet
        } catch (IOException | IllegalArgumentException e) {
            unreadable = file.getFileName() + " could not be read (" + e + ")";
            McbcMod.LOG.warn("[mcbc] farms", e);
        }
    }

    /** "|dimension|world" of where the player is, or null. */
    private static String here(Minecraft mc) {
        WorldRef w = TacticalWorldResolver.resolve(mc);
        return w == null ? null : "|" + w.dimensionKey() + "|" + w.serverKey();
    }

    /** The farms of the world and dimension the player is in, by name. */
    public static List<Farm> here() {
        List<Farm> out = new ArrayList<>();
        if (ALL.isEmpty()) return out;
        String here = here(Minecraft.getInstance());
        if (here == null) return out;
        for (String key : ALL.stringPropertyNames()) {
            int bar = key.indexOf('|');
            if (bar <= 0 || !key.substring(bar).equals(here)) continue;
            Farm f = Farm.decode(key.substring(0, bar), ALL.getProperty(key));
            if (f != null) out.add(f);
        }
        out.sort(Comparator.comparing(Farm::name));
        return out;
    }

    /** {@link #here} as a run keeps off them: each box with what is kept round it ({@link Farm#kept}). */
    static List<Farm> kept() {
        List<Farm> out = new ArrayList<>();
        for (Farm f : here()) out.add(f.kept());
        return out;
    }

    public static Farm named(String name) {
        for (Farm f : here()) if (f.name().equals(name)) return f;
        return null;
    }

    /** Adds the farm to the world the player is in; why not, or null. */
    public static String add(Farm f) {
        String bad = f.problem();
        if (bad != null) return bad;
        if (unreadable != null) return unreadable;
        String here = here(Minecraft.getInstance());
        if (here == null) return "cannot tell which world this is";
        Farm old = named(f.name());
        if (old != null && !old.equals(f)) return "there is a farm " + f.name() + " already (" + old.boxText() + "); /mcbc farm remove " + f.name() + " first";
        ALL.setProperty(f.name() + here, f.encode());
        return save();
    }

    /** Why not, or null. */
    public static String remove(String name) {
        if (unreadable != null) return unreadable;
        String here = here(Minecraft.getInstance());
        if (here == null || ALL.remove(name + here) == null) return "no farm " + name + " here (/mcbc farm list)";
        return save();
    }

    private static String save() {
        if (file == null) return null;
        try (Writer w = Files.newBufferedWriter(file)) {
            ALL.store(w, "MCB Builder (client): farms, name|dimension|world = kind x0 y0 z0 x1 y1 z1");
            return null;
        } catch (IOException e) {
            McbcMod.LOG.warn("[mcbc] farms", e);
            return "could not save " + file.getFileName() + ": " + e.getMessage() + " (the change holds until the game closes)";
        }
    }
}
