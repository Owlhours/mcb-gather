package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import mcbc.record.Recorder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The run recorder: off unless switched on. */
class RecorderTest {
    static final long SEED = -5231890467312984455L;
    final Client c = new Client();
    final IntegratedServer server = Client.make(IntegratedServer.class);
    @TempDir Path dir;

    @BeforeEach void singleplayer() {
        Assumptions.assumeTrue(System.getenv("MCBC_RECORD") == null, "MCBC_RECORD is set in this shell");
        System.clearProperty("mcbc.record");
        mcbc.GatherConfig.record = false;
        System.setProperty("mcbc.record.dir", dir.toString());
        Client.set(Minecraft.class, "singleplayerServer", c.mc, server);
        Client.set(Player.class, "gameProfile", c.me, new GameProfile(UUID.randomUUID(), "Steve"));
        // the server's overworld, with a seed
        ServerLevel overworld = Client.make(ServerLevel.class);
        var options = Client.make(WorldGenSettings.class);
        Client.set(WorldGenSettings.class, "options", options, new WorldOptions(SEED, true, false));
        Client.set(ServerLevel.class, "server", overworld, server);
        Client.set(MinecraftServer.class, "worldGenSettings", server, options);
        Client.set(MinecraftServer.class, "levels", server, new LinkedHashMap<>(Map.of(Level.OVERWORLD, overworld)));
        assertEquals(SEED, server.overworld().getSeed());
    }

    @AfterEach void off() {
        Recorder.stop("test over");
        mcbc.GatherConfig.record = false;
        System.clearProperty("mcbc.record");
        System.clearProperty("mcbc.record.dir");
    }

    void start() { Recorder.gatherStart(c.mc, "hut.schem", new int[] {1, 64, 2}, new int[] {3, 4, 5}, Map.of("dirt", 32)); }

    /** The rows of the one recording under {@link #dir}, after closing it. */
    List<String> recorded() throws IOException {
        Recorder.stop("test over");
        Path file;
        try (Stream<Path> s = Files.walk(dir)) { file = s.filter(p -> p.endsWith("rec.tsv.gz")).findFirst().orElseThrow(); }
        try (var in = new GZIPInputStream(Files.newInputStream(file))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }

    @Test void offByDefault() throws IOException {
        assertFalse(Recorder.enabled());
        start();
        assertFalse(Recorder.active);
        try (Stream<Path> s = Files.list(dir)) { assertEquals(List.of(), s.toList(), "nothing may be written"); }
    }

    @Test void onlyAClearYesSwitchesItOn() {
        for (String v : new String[] {"on", "ON", "1", "true", "yes"}) { System.setProperty("mcbc.record", v); assertTrue(Recorder.enabled(), v); }
        for (String v : new String[] {"off", "0", "false", "no", "of", "fasle"}) { System.setProperty("mcbc.record", v); assertFalse(Recorder.enabled(), v); }
    }

    /** The settings read as at the game's start: the builder's file, then gathering's part of it. */
    private static void load(Path config) {
        mcbc.Config.load(config);
        try {
            var init = mcbc.GatherConfig.class.getDeclaredMethod("init");
            init.setAccessible(true);
            init.invoke(null);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        finally { mcbc.Hooks.CONFIG_LOADED.clear(); }
    }

    @Test void theConfigFileCanSwitchItOn(@TempDir Path config) throws IOException {
        Path file = config.resolve("mcb-client.properties");
        Files.writeString(file, "record=on\n");
        load(config);
        assertTrue(Recorder.enabled());
        assertTrue(Files.readString(file).contains("record=on"), "the rewritten file keeps the line");
        start();
        assertTrue(Recorder.active);
    }

    @Test void theConfigFileHasItOffUntilChanged(@TempDir Path config) throws IOException {
        load(config);
        assertFalse(Recorder.enabled());
        assertTrue(Files.readString(config.resolve("mcb-client.properties")).contains("record=off"));
    }

    @Test void theJvmArgumentBeatsTheFile() {
        mcbc.GatherConfig.record = true;
        System.setProperty("mcbc.record", "off");
        assertFalse(Recorder.enabled());
        mcbc.GatherConfig.record = false;
        System.setProperty("mcbc.record", "on");
        assertTrue(Recorder.enabled());
    }

    /** The number must not reach the chat (the game logs it), the mod's log or a recording. */
    @Test void theSeedIsNeverShownOrWritten() throws Exception {
        System.setProperty("mcbc.record", "on");
        var log = new StringWriter();
        Client.set(mcbc.McbcMod.class, "eventLog", null, new PrintWriter(log, true));
        SeedMap.manualSeed = SEED;
        Client.set(Level.class, "dimension", c.level, Level.OVERWORLD);
        try {
            start();
            String reply = SeedMap.describe(c.mc);   // what /mcbc seed answers
            assertTrue(reply.contains("the seed you gave is set"), reply);
            assertFalse(reply.contains(Long.toString(SEED)), reply);
            mcbc.McbcMod.event(reply);
            mcbc.McbcMod.event("control: mcbc seed " + SEED);
            Recorder.event("chat", "Seed: [" + SEED + "]");   // the game's /seed answer, as a chat line
            List<String> rows = recorded();
            assertFalse(rows.get(0).contains("\"seed\""), "the header: " + rows.get(0));
            for (String r : rows) assertFalse(r.contains(Long.toString(SEED)), r);
            assertFalse(log.toString().contains(Long.toString(SEED)), log.toString());
            assertTrue(log.toString().contains("control: mcbc seed <hidden>"), log.toString());
        } finally {
            SeedMap.manualSeed = null;
            Client.set(mcbc.McbcMod.class, "eventLog", null, null);
        }
    }

    @Test void onlyANumberAfterSeedIsHidden() {
        assertEquals("seed <hidden> set", mcbc.Redact.seed("seed -12 set"));
        assertEquals("seed <hidden>", mcbc.Redact.seed("Seed: [42]"));
        String plain = "  seed map: nothing grows it within 2048 blocks";
        assertEquals(plain, mcbc.Redact.seed(plain));
    }

    @Test void recordsWhenSwitchedOn() throws IOException {
        System.setProperty("mcbc.record", "on");
        start();
        assertTrue(Recorder.active);
        Recorder.event("state", "RUNNING");
        List<String> rows = recorded();
        assertTrue(rows.get(0).startsWith("H\t{\"format\":\"mcbrec\""), rows.get(0));
        assertTrue(rows.stream().anyMatch(r -> r.endsWith("\tstate\tRUNNING")), rows.toString());
    }
}
