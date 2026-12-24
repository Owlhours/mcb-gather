package mcbc;

/** Gathering's settings. The first three are kept in the builder's file, config/mcb-client.properties, next to its own. */
public final class GatherConfig {
    private GatherConfig() { }

    /** (gather) Containers within this many blocks of where /mcbc gather is run are the base's storage: looked into
     *  first and used before anything is crafted or gathered. 0 = only what is carried (and the supply containers). */
    public static int baseRadius = 48;
    /** (gather) The base, for gathering: the containers' area plus this many blocks around it. Nothing in it is broken,
     *  and Baritone places nothing in it. */
    public static int baseMargin = 24;
    /** The run recorder (docs/RECORDING.md): off unless {@code record=on} in the file; -Dmcbc.record / MCBC_RECORD beat this. */
    public static boolean record = false;
    /** Clearing passes of a gathered build while each leaves fewer blocks (the first included). */
    public static int maxClearPasses = Integer.getInteger("mcbc.maxClearPasses", 5);

    /** Now, and whenever the file is read again (/mcbc reload). */
    static void init() {
        Hooks.CONFIG_LOADED.add(GatherConfig::read);
        read();
        Config.save();   // (the file shows them from the first start on)
    }

    private static void read() {
        baseRadius = Math.max(0, number("baseRadius", baseRadius));
        baseMargin = Math.max(4, number("baseMargin", baseMargin));
        record = mcbc.record.Recorder.isOn(Config.others.getProperty("record", "off"));
        keep();
    }

    private static void keep() {
        Config.others.setProperty("baseRadius", "" + baseRadius);
        Config.others.setProperty("baseMargin", "" + baseMargin);
        Config.others.setProperty("record", record ? "on" : "off");
    }

    static void save() {
        keep();
        Config.save();
    }

    private static int number(String key, int def) { return (int) Config.d(Config.others, key, def); }
}
