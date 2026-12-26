package mcbc.gather;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.authlib.GameProfile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import mcbc.record.Recorder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.Hud;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.server.IntegratedPlayerList;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Other players' names stay out of what the mod writes. */
class PlayerNamesTest {
    static final String OTHER = "Alex_99";
    final Client c = new Client();

    @AfterEach void off() {
        Recorder.stop("test over");
        System.clearProperty("mcbc.record");
        System.clearProperty("mcbc.record.dir");
        Client.set(mcbc.Baritones.class, "present", null, null);
    }

    static final class Other extends RemotePlayer {
        private Other() { super(null, null); }
        @Override public boolean isSpectator() { return false; }
    }

    static <T extends Player> T named(Class<T> type, String name) {
        T p = Client.make(type);
        Client.set(Player.class, "gameProfile", p, new GameProfile(UUID.randomUUID(), name));
        return p;
    }

    @Test void theSafetyStopDoesNotNameThePlayer() {
        var job = Client.make(mcbc.Job.class);
        Client.set(mcbc.Job.class, "setup", job, mcbc.BuildSetup.PLAYER);
        Client.set(Player.class, "foodData", c.me, new net.minecraft.world.food.FoodData());
        Other other = named(Other.class, OTHER);
        Client.set(Entity.class, "position", other, c.me.position().add(new Vec3(3, 0, 0)));
        c.level.others = List.of(other);
        assertEquals("another player 3 blocks away", mcbc.Safety.check(c.mc, job));
    }

    @Test void noOtherPlayerIsNamedInARecording(@TempDir Path dir) throws IOException {
        Assumptions.assumeTrue(System.getenv("MCBC_RECORD") == null, "MCBC_RECORD is set in this shell");
        System.setProperty("mcbc.record", "on");
        System.setProperty("mcbc.record.dir", dir.toString());
        Client.set(mcbc.Baritones.class, "present", null, Boolean.FALSE);
        // a singleplayer world opened to LAN: the player and a guest
        Client.set(Player.class, "gameProfile", c.me, new GameProfile(UUID.randomUUID(), "Steve"));
        IntegratedServer server = Client.make(IntegratedServer.class);
        IntegratedPlayerList players = Client.make(IntegratedPlayerList.class);
        Client.set(PlayerList.class, "players", players, List.of(named(ServerPlayer.class, "Steve"), named(ServerPlayer.class, OTHER)));
        Client.set(MinecraftServer.class, "playerList", server, players);
        Client.set(Minecraft.class, "singleplayerServer", c.mc, server);
        Hud hud = Client.make(Hud.class);
        ChatComponent chat = Client.make(ChatComponent.class);
        List<GuiMessage> lines = new ArrayList<>();   // newest first, as the game keeps them
        Client.set(ChatComponent.class, "allMessages", chat, lines);
        Client.set(Hud.class, "chat", hud, chat);
        Client.set(Gui.class, "hud", c.mc.gui, hud);

        Recorder.gatherStart(c.mc, "hut.schem", new int[] {1, 64, 2}, new int[] {3, 4, 5}, Map.of("dirt", 32));
        say(lines, GuiMessageSource.SYSTEM_SERVER, OTHER + " joined the game");
        say(lines, GuiMessageSource.PLAYER, "<" + OTHER + "> hi");
        say(lines, GuiMessageSource.SYSTEM_SERVER, "[MCB] paused: another player 3 blocks away");
        say(lines, GuiMessageSource.SYSTEM_CLIENT, "[Baritone] Following " + OTHER);
        say(lines, GuiMessageSource.SYSTEM_SERVER, "Somebody_Who_Left left the game");
        Recorder.clientTick(c.mc);
        Recorder.event("death", "Steve was slain by " + OTHER);
        Recorder.event("bari_proc", "Following [RemotePlayer['" + OTHER + "'/12]]");
        Recorder.stop("test over");

        Path file;
        try (Stream<Path> s = Files.walk(dir)) { file = s.filter(p -> p.endsWith("rec.tsv.gz")).findFirst().orElseThrow(); }
        List<String> rows;
        try (var in = new GZIPInputStream(Files.newInputStream(file))) { rows = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList(); }
        for (String r : rows) assertFalse(r.contains(OTHER) || r.contains("Somebody_Who_Left"), r);
        assertEquals(List.of("[MCB] paused: another player 3 blocks away", "[Baritone] Following <player>"),
            rows.stream().map(r -> r.split("\t")).filter(f -> f[0].equals("E") && f[2].equals("chat")).map(f -> f[3]).toList());
        assertTrue(rows.stream().anyMatch(r -> r.endsWith("\tdeath\tSteve was slain by <player>")), rows.toString());
    }

    private static void say(List<GuiMessage> lines, GuiMessageSource source, String text) {
        lines.add(0, new GuiMessage(0, Component.literal(text), null, source, null));
    }
}
