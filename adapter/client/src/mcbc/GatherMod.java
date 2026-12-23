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
import mcb.mc.GameStates;
import mcb.schem.Schem;
import mcbc.gather.GatherRun;
import mcbc.gather.SeedMap;
import mcbc.record.Recorder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/** Gathering's client entrypoint, after the builder's: hangs gathering into the builder ({@link Hooks}) and adds
 *  /mcbc gather, base and seed. */
public final class GatherMod implements ClientModInitializer {
    /** The step clock is on (test client): the bot's rules then go by the game's ticks. */
    private static final boolean STEP = StepOpts.stepMode(System.getProperty("mcbc.clientRate"), System.getenv("MCBC_CLIENT_RATE"));

    @Override
    public void onInitializeClient() {
        GatherConfig.init();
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
        Hooks.TICK.add(Recorder::clientTick);
        Hooks.EVENTS.add(m -> Recorder.event("mcbc", m));
        Hooks.HOLDERS.add(new Run());
    }

    /** The gathering run, as the builder sees it. */
    private static final class Run implements Hooks.Holder {
        @Override public String busy() { return GatherBridge.gathering() ? "gathering for a build is running" : null; }

        @Override public boolean pause(Minecraft mc, String why) {
            GatherRun g = GatherRun.current;
            if (g == null || g.state() != GatherRun.State.RUNNING) return false;
            g.pause(mc, why);
            return true;
        }

        @Override public boolean resume(Minecraft mc) {
            GatherRun g = GatherRun.current;
            if (g == null || g.state() != GatherRun.State.PAUSED) return false;
            g.resume(mc);
            return true;
        }

        @Override public boolean stop(Minecraft mc, String why) {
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
                        .executes(c -> gather(c, new BlockPos(IntegerArgumentType.getInteger(c, "x"), IntegerArgumentType.getInteger(c, "y"), IntegerArgumentType.getInteger(c, "z")))))))))
            .then(literal("base")
                .executes(c -> { McbcMod.say(c, GatherConfig.baseRadius > 0 ? "gathering uses the containers within " + GatherConfig.baseRadius + " blocks of where /mcbc gather is run (/mcbc base <blocks>, 0 = off)" : "gathering uses no base containers (/mcbc base <blocks> to turn it on)"); return 1; })
                .then(argument("radius", IntegerArgumentType.integer(0, 128)).executes(c -> {
                    GatherConfig.baseRadius = IntegerArgumentType.getInteger(c, "radius");
                    GatherConfig.save();
                    McbcMod.say(c, GatherConfig.baseRadius > 0 ? "gathering uses the containers within " + GatherConfig.baseRadius + " blocks" : "gathering uses no base containers");
                    return 1; })))
            .then(literal("seed").executes(c -> { McbcMod.say(c, SeedMap.describe(c.getSource().getClient())); return 1; })
                .then(literal("on").executes(c -> { SeedMap.enabled = true; McbcMod.say(c, SeedMap.describe(c.getSource().getClient())); return 1; }))
                .then(literal("off").executes(c -> { SeedMap.enabled = false; McbcMod.say(c, "the seed map is off: gathering searches with Baritone only"); return 1; }))
                .then(literal("world").executes(c -> { SeedMap.manualSeed = null; McbcMod.say(c, SeedMap.describe(c.getSource().getClient())); return 1; }))
                .then(argument("seed", LongArgumentType.longArg()).executes(c -> { SeedMap.manualSeed = LongArgumentType.getLong(c, "seed"); McbcMod.say(c, SeedMap.describe(c.getSource().getClient())); return 1; }))));
    }

    private static int gather(CommandContext<FabricClientCommandSource> c, BlockPos origin) {
        String name = StringArgumentType.getString(c, "name");
        Path file = McbcMod.find(name);
        if (file == null) return McbcMod.fail(c, "no schematic " + name + " in " + McbcMod.schematicDir() + " (/mcbc list)");
        Schem schem;
        try { schem = GameStates.reader().read(file); }
        catch (IOException | RuntimeException e) { return McbcMod.fail(c, "cannot read " + file.getFileName() + ": " + e.getMessage()); }
        return GatherBridge.command(c, file.getFileName().toString(), schem, origin);
    }
}
