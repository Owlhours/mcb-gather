package mcbc;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import java.io.IOException;
import java.nio.file.Path;
import mcb.gather.StepOpts;
import mcb.schem.Schem;
import mcbc.gather.FarmRun;
import mcbc.gather.FarmStore;
import mcbc.gather.GatherRun;
import mcbc.gather.NetherRun;
import mcbc.gather.SeedMap;
import mcbc.record.Recorder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** Gathering's client entrypoint, after the builder's: hangs gathering into the builder ({@link Hooks}) and adds
 *  /mcbc gather, nether, base, farm and seed. */
public final class GatherMod implements ClientModInitializer {
    /** The step clock is on (test client): the bot's rules then go by the game's ticks. */
    private static final boolean STEP = StepOpts.stepMode(System.getProperty("mcbc.clientRate"), System.getenv("MCBC_CLIENT_RATE"));

    @Override
    public void onInitializeClient() {
        GatherConfig.init();
        FarmStore.load(net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir());
        hooks();
        ClientCommandRegistrationCallback.EVENT.register((d, ctx) -> register(d));
        Recorder.init();
    }

    /** What the builder calls of gathering. */
    static void hooks() {
        LocalClient.answersLate = Answers.LATE;
        mcbc.testhooks.HookRegistry.register("gather", GatherRun::describe);
        mcbc.tactical.GatherOffer.now = new mcbc.tactical.GatherOffer.Source() {
            @Override public boolean gathering() { return GatherBridge.gathering(); }
            @Override public boolean surveying() { return GatherBridge.surveying(); }
            @Override public boolean pending(String args) { return GatherBridge.pending(args); }
            @Override public boolean looksInChestsFirst() { return GatherConfig.baseRadius > 0; }
        };
        GameTime.byTicks = mc -> STEP && mc.getSingleplayerServer() != null;
        Hooks.TICK.add(GatherRun::tick);
        Hooks.TICK.add(NetherRun::tick);
        Hooks.TICK.add(FarmRun::tick);
        Hooks.TICK.add(Recorder::clientTick);
        Hooks.HANDS.add(Care::hands);
        Hooks.ATTACKING.add(mcbc.gather.AimFree::holding);
        Hooks.HOLDS_BREAK.add(FarmRun::chopping);
        Hooks.MOVING.add(() -> {
            GatherRun g = GatherRun.current;
            return g != null && g.state() != GatherRun.State.DONE || FarmRun.active() && !FarmRun.paused();
        });
        SupplyStock.mayTake = mcbc.gather.Chests::usable;
        Hooks.EVENTS.add(m -> Recorder.event("mcbc", m));
        Hooks.MOUSE.add(GatherRun::ownerMouse);
        Hooks.HOLDERS.add(new Run());
    }

    /** The gathering run, the trip to the Nether and a farm harvest, as the builder sees them. */
    private static final class Run implements Hooks.Holder {
        @Override public String busy() { return GatherBridge.gathering() ? "gathering for a build is running" : NetherRun.running() ? "a nether run is going" : FarmRun.active() ? "a farm harvest is running" : null; }

        @Override public boolean pause(Minecraft mc, String why) {
            GatherRun g = GatherRun.current;
            if (g != null && g.walkingBack() && McbcPort.pauseReason() != null) { GatherBridge.holdBuild(why); return true; }   // (pressed at a walking bot: stop it)
            if (g == null || g.state() != GatherRun.State.RUNNING) {
                if (!FarmRun.active() || FarmRun.paused()) return false;
                FarmRun.pause(mc, why);
                return true;
            }
            g.pause(mc, why);
            return true;
        }

        @Override public boolean resume(Minecraft mc) {
            GatherRun g = GatherRun.current;
            if (g == null || g.state() != GatherRun.State.PAUSED) {
                if (!FarmRun.paused()) return false;
                FarmRun.resume(mc);
                return true;
            }
            g.resume(mc);
            return true;
        }

        @Override public boolean stop(Minecraft mc, String why) {
            if (FarmRun.active()) { FarmRun.stop(mc, why); return true; }
            NetherRun n = NetherRun.current;
            if (n != null) { n.stop(mc, why); return true; }
            GatherRun g = GatherRun.current;
            if (g == null) return false;
            g.stop(mc, why);
            return true;
        }
    }

    // ------------------------------------------------------------------ commands
    /** Adds to the builder's /mcbc (Brigadier merges the two). */
    static void register(CommandDispatcher<FabricClientCommandSource> d) {
        d.register(literal("mcbc")
            .then(literal("gather")
                .then(argument("name", StringArgumentType.string()).suggests((c, b) -> { for (String n : McbcMod.listNames()) b.suggest(McbcMod.quoteIfNeeded(n)); return b.buildFuture(); })
                    .executes(c -> gather(c, null))
                    .then(argument("x", IntegerArgumentType.integer()).then(argument("y", IntegerArgumentType.integer()).then(argument("z", IntegerArgumentType.integer())
                        .executes(c -> gather(c, new BlockPos(IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "y"), IntegerArgumentType.getInteger(c, "z"))))
                        // (farms) one more item to come home with, such as the shears for a sheep pen
                        .then(literal("with").then(argument("item", StringArgumentType.word())
                            .executes(c -> gather(c, new BlockPos(IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "y"), IntegerArgumentType.getInteger(c, "z")))))))))))
            .then(literal("nether")
                .then(literal("portal").executes(c -> nether(c, NetherRun.Mode.PORTAL)))
                .then(literal("secure").executes(c -> nether(c, NetherRun.Mode.SECURE)))
                .then(literal("return").executes(c -> nether(c, NetherRun.Mode.RETURN)))
                .then(literal("gather").then(argument("item", StringArgumentType.string())
                    .suggests((c, b) -> { mcb.gather.Sources.NETHER.stream().map(mcb.gather.Sources.Natural::drops).distinct().forEach(b::suggest); return b.buildFuture(); })
                    .then(argument("count", IntegerArgumentType.integer(1, 1024)).executes(c ->
                        told(c, NetherRun.gather(c.getSource().getClient(), StringArgumentType.getString(c, "item"), IntegerArgumentType.getInteger(c, "count")))))))
                .then(literal("blazes").executes(c -> blazes(c, Integer.getInteger("mcbc.rods", 10)))
                    .then(argument("rods", IntegerArgumentType.integer(1, 256)).executes(c -> blazes(c, IntegerArgumentType.getInteger(c, "rods"))))))
            .then(literal("base")
                .executes(c -> { McbcMod.say(c, GatherConfig.baseRadius > 0 ? "gathering looks in your supply containers (/mcbc supply) within " + GatherConfig.baseRadius + " blocks of where /mcbc gather is run, and digs nothing up round the others (/mcbc base <blocks>, 0 = off)" : "gathering looks in no containers first (/mcbc base <blocks> to turn it on)"); return 1; })
                .then(argument("radius", IntegerArgumentType.integer(0, 128)).executes(c -> {
                    GatherConfig.baseRadius = IntegerArgumentType.getInteger(c, "radius");
                    GatherConfig.save();
                    McbcMod.say(c, GatherConfig.baseRadius > 0 ? "gathering looks in your supply containers within " + GatherConfig.baseRadius + " blocks" : "gathering looks in no containers first");
                    return 1; })))
            .then(literal("farm")
                .then(literal("add").then(argument("name", StringArgumentType.word()).then(literal(mcb.gather.Farm.CANE)
                    .then(argument("x1", IntegerArgumentType.integer()).then(argument("y1", IntegerArgumentType.integer()).then(argument("z1", IntegerArgumentType.integer())
                    .then(argument("x2", IntegerArgumentType.integer()).then(argument("y2", IntegerArgumentType.integer()).then(argument("z2", IntegerArgumentType.integer())
                        .executes(c -> farmAdd(c, mcb.gather.Farm.CANE)))))))))))
                .then(literal("add").then(argument("name", StringArgumentType.word()).then(literal(mcb.gather.Farm.SHEEP)
                    .then(argument("x1", IntegerArgumentType.integer()).then(argument("y1", IntegerArgumentType.integer()).then(argument("z1", IntegerArgumentType.integer())
                    .then(argument("x2", IntegerArgumentType.integer()).then(argument("y2", IntegerArgumentType.integer()).then(argument("z2", IntegerArgumentType.integer())
                        .executes(c -> farmAdd(c, mcb.gather.Farm.SHEEP)))))))))))
                .then(literal("add").then(argument("name", StringArgumentType.word()).then(literal(mcb.gather.Farm.CHEST)
                    .then(argument("x1", IntegerArgumentType.integer()).then(argument("y1", IntegerArgumentType.integer()).then(argument("z1", IntegerArgumentType.integer())
                    .then(argument("x2", IntegerArgumentType.integer()).then(argument("y2", IntegerArgumentType.integer()).then(argument("z2", IntegerArgumentType.integer())
                        .executes(c -> farmAdd(c, mcb.gather.Farm.CHEST)))))))))))
                .then(literal("add").then(argument("name", StringArgumentType.word()).then(literal(mcb.gather.Farm.TREES)
                    .then(argument("x1", IntegerArgumentType.integer()).then(argument("y1", IntegerArgumentType.integer()).then(argument("z1", IntegerArgumentType.integer())
                    .then(argument("x2", IntegerArgumentType.integer()).then(argument("y2", IntegerArgumentType.integer()).then(argument("z2", IntegerArgumentType.integer())
                        .executes(c -> farmAdd(c, mcb.gather.Farm.TREES)))))))))))
                .then(literal("add").then(argument("name", StringArgumentType.word()).then(literal(mcb.gather.Farm.COBBLE)
                    .then(argument("x1", IntegerArgumentType.integer()).then(argument("y1", IntegerArgumentType.integer()).then(argument("z1", IntegerArgumentType.integer())
                    .then(argument("x2", IntegerArgumentType.integer()).then(argument("y2", IntegerArgumentType.integer()).then(argument("z2", IntegerArgumentType.integer())
                        .executes(c -> farmAdd(c, mcb.gather.Farm.COBBLE)))))))))))
                .then(literal("list").executes(GatherMod::farmList))
                .then(literal("remove").then(farmName().executes(GatherMod::farmRemove)))
                .then(literal("harvest").then(farmName().executes(GatherMod::farmHarvest))))
            .then(literal("seed").executes(c -> { McbcMod.say(c, SeedMap.describe(c.getSource().getClient())); return 1; })
                .then(literal("on").executes(c -> { SeedMap.enabled = true; McbcMod.say(c, SeedMap.describe(c.getSource().getClient())); return 1; }))
                .then(literal("off").executes(c -> { SeedMap.enabled = false; McbcMod.say(c, "the seed map is off: gathering searches with Baritone only"); return 1; }))
                .then(literal("world").executes(c -> { SeedMap.manualSeed = null; McbcMod.say(c, SeedMap.describe(c.getSource().getClient())); return 1; }))
                .then(argument("seed", LongArgumentType.longArg()).executes(c -> { SeedMap.manualSeed = LongArgumentType.getLong(c, "seed"); McbcMod.say(c, SeedMap.describe(c.getSource().getClient())); return 1; }))));
    }

    // ------------------------------------------------------------------ farms
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<FabricClientCommandSource, String> farmName() {
        return argument("name", StringArgumentType.word()).suggests((c, b) -> { for (var f : FarmStore.here()) b.suggest(f.name()); return b.buildFuture(); });
    }

    /** A run holds a copy of the farms in its guard, so they are not changed under it. */
    private static boolean running() { return GatherBridge.gathering() || FarmRun.active(); }

    private static int farmAdd(CommandContext<FabricClientCommandSource> c, String kind) {
        if (running()) return McbcMod.fail(c, "a run is going; /mcbc stop first");
        var f = mcb.gather.Farm.of(StringArgumentType.getString(c, "name"), kind,
            new mcb.gather.Cell(IntegerArgumentType.getInteger(c, "x1"), IntegerArgumentType.getInteger(c, "y1"), IntegerArgumentType.getInteger(c, "z1")),
            new mcb.gather.Cell(IntegerArgumentType.getInteger(c, "x2"), IntegerArgumentType.getInteger(c, "y2"), IntegerArgumentType.getInteger(c, "z2")));
        String why = FarmStore.add(f);
        if (why != null) return McbcMod.fail(c, why);
        McbcMod.say(c, "farm " + f.name() + " (" + f.kind() + "): " + f.boxText() + ". Gathering breaks and places nothing in it or right round it; /mcbc farm harvest " + f.name() + " harvests it.");
        return 1;
    }

    private static int farmList(CommandContext<FabricClientCommandSource> c) {
        var farms = FarmStore.here();
        if (farms.isEmpty()) return McbcMod.fail(c, "no farms in this world (/mcbc farm add <name> cane x1 y1 z1 x2 y2 z2)");
        for (var f : farms) McbcMod.say(c, "  " + f.name() + " (" + f.kind() + "): " + f.boxText());
        return farms.size();
    }

    private static int farmRemove(CommandContext<FabricClientCommandSource> c) {
        if (running()) return McbcMod.fail(c, "a run is going; /mcbc stop first");
        String name = StringArgumentType.getString(c, "name");
        String why = FarmStore.remove(name);
        if (why != null) return McbcMod.fail(c, why);
        McbcMod.say(c, "farm " + name + " removed (its blocks are as they were)");
        return 1;
    }

    private static int farmHarvest(CommandContext<FabricClientCommandSource> c) {
        String name = StringArgumentType.getString(c, "name");
        var f = FarmStore.named(name);
        if (f == null) return McbcMod.fail(c, "no farm " + name + " in this world (/mcbc farm list)");
        if (Driver.job != null) return McbcMod.fail(c, "a build is running (" + Driver.job.name + "); /mcbc stop first");
        String other = Hooks.other();
        if (other != null) return McbcMod.fail(c, other);
        String why = FarmRun.start(c.getSource().getClient(), f);
        if (why != null) return McbcMod.fail(c, why);
        Driver.preview = null;
        return 1;
    }

    /** Blaze rods from the spawner next to the player, out of a room built round it. */
    private static int blazes(CommandContext<FabricClientCommandSource> c, int rods) { return told(c, NetherRun.startBlazes(c.getSource().getClient(), rods)); }

    /** A nether portal from what is carried, through it, and back or closed in on the other side. */
    private static int nether(CommandContext<FabricClientCommandSource> c, NetherRun.Mode mode) { return told(c, NetherRun.start(c.getSource().getClient(), mode)); }

    /** {@code why}: why it did not start; null when it did. */
    private static int told(CommandContext<FabricClientCommandSource> c, String why) { return why == null ? 1 : McbcMod.fail(c, why); }

    private static int gather(CommandContext<FabricClientCommandSource> c, BlockPos origin) {
        String name = StringArgumentType.getString(c, "name");
        Path file = McbcMod.find(name);
        if (file == null) return McbcMod.fail(c, "no schematic " + name + " in " + McbcMod.schematicDir() + " (/mcbc list)");
        Schem schem;
        try { schem = SchemFile.read(file); }
        catch (IOException | RuntimeException e) { return McbcMod.fail(c, "cannot read " + file.getFileName() + ": " + e.getMessage()); }
        GatherBridge.extra = null;
        if (c.getNodes().stream().anyMatch(n -> n.getNode().getName().equals("with"))) {
            String id = StringArgumentType.getString(c, "item");
            var rid = net.minecraft.resources.Identifier.tryParse(id);
            GatherBridge.extra = rid == null ? null : net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(rid).orElse(null);
            if (GatherBridge.extra == null) return McbcMod.fail(c, "no item " + id);
        }
        return GatherBridge.command(c, file.getFileName().toString(), schem, origin);
    }
}
