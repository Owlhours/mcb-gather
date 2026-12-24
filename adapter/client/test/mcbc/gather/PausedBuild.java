package mcbc.gather;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.item.Item;

/** Tests only: the builder's job of a gathered build that is paused, as the gathering run sees it (no bot thread). */
final class PausedBuild {
    final Object job;
    private static final Class<?> JOB, STATE;
    static {
        try { JOB = Class.forName("mcbc.Job"); STATE = Class.forName("mcbc.Job$State"); }
        catch (ClassNotFoundException e) { throw new ExceptionInInitializerError(e); }
    }

    PausedBuild(Client c, String reason) {
        job = Client.make(JOB);
        set("mc", c.mc);
        set("name", "test");
        set("meteorSwitchedOff", new ArrayList<String>());
        set("notCleared", new ArrayList<int[]>());
        set("setbackTimes", new mcb.game.GameTimers.Setbacks(mcbc.GameTime.CLOCK));
        set("restockItem", -1);
        setup(0, true);
        set("doWithout", new java.util.HashSet<Integer>());
        pause(reason);
        Client.set(net.minecraft.client.Minecraft.class, "gameThread", c.mc, Thread.currentThread());
        Client.set(driver(), "job", null, job);
    }

    private static Class<?> driver() {
        try { return Class.forName("mcbc.Driver"); } catch (ClassNotFoundException e) { throw new AssertionError(e); }
    }

    static void clear() { Client.set(driver(), "job", null, null); Client.set(driver(), "last", null, null); }

    /** Paused for this reason (as Job.pause leaves it). */
    void pause(String reason) { state("PAUSED"); set("pauseReason", reason); set("resumeAsked", false); }

    @SuppressWarnings({"unchecked", "rawtypes"}) void state(String s) { set("state", Enum.valueOf((Class) STATE, s)); }

    PausedBuild outOf(Item item, int n) { set("restockItem", mcb.mc.BlockFacts.itemId(item)); set("restockCount", n); return this; }

    /** What the builder found it still needs when it paused, and the temporary blocks it wants at least. */
    PausedBuild stillNeeds(java.util.Map<Item, Integer> items, int temp) {
        var need = new java.util.LinkedHashMap<Integer, Integer>();
        items.forEach((i, n) -> need.put(mcb.mc.BlockFacts.itemId(i), n));
        set("restockNeed", need);
        setup(temp, true);
        return this;
    }

    /** What its starter asked for: temporary blocks at least, and whether it goes on by itself. */
    void setup(int temp, boolean unwatched) { set("setup", new mcbc.BuildSetup(temp, true, false, 5, true, true, true, unwatched, true, b -> { })); }

    void set(String field, Object v) { Client.set(JOB, field, job, v); }
    Object get(String field) { return Client.get(JOB, field, job); }
    boolean resumeAsked() { return (Boolean) get("resumeAsked"); }
    String reason() { return (String) get("pauseReason"); }
    String state() { return get("state").toString(); }
    String endText() { return (String) get("endText"); }

    /** A call of the job's own, as /mcbc pause makes it. */
    void call(String method, String arg) {
        try {
            var m = JOB.getDeclaredMethod(method, String.class);
            m.setAccessible(true);
            m.invoke(job, arg);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
