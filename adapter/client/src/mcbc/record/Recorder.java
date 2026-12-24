package mcbc.record;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPOutputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The run recorder: while a gathering run goes on in singleplayer, writes what happened, tick by tick, so a replay
 * viewer can play it back (blocks breaking and going down at the moment they did, the player moving each tick, its
 * inventory, health and air, and what the bot thought it was doing).
 *
 * <p>Off by default. {@code record=on} in {@code config/mcb-client.properties}, {@code -Dmcbc.record=on} or env
 * {@code MCBC_RECORD=on} turns it on for gathering runs (the property or env, when given, beats the file);
 * {@code mcbc.record.dir} / {@code MCBC_RECORD_DIR} is where recordings go (default {@code <game dir>/mcb-recordings}),
 * one folder per run under a folder per day ({@code <dir>/<yyyy-mm-dd>/<name>/rec.tsv.gz}), so old days are easy to
 * delete; {@code mcbc.record.name} / {@code MCBC_RECORD_NAME} names the run folder.
 *
 * <p>Block changes come from the integrated server (every change of a loaded cell within {@code mcbc.record.radius},
 * default 64, of the player, wherever the client looks: fluids, falling blocks, leaves decaying included), as do the
 * player rows. The file is gzip, flushed about every second, so a run that ends in a death, a kill or a crash keeps all
 * but its last second. Format: {@code docs/RECORDING.md}.
 */
public final class Recorder {
    private Recorder() { }

    /** True while a recording is open (read by the block-change mixin on the server thread before anything else). */
    public static volatile boolean active;
    /** The server tick the last server tick ended at; client-side rows are stamped with it. */
    static volatile int tick;
    private static volatile double px, pz;
    private static volatile boolean breaking;
    private static int radius2 = 64 * 64;

    private static BufferedWriter out;
    private static Path file;
    private static MinecraftServer server;
    private static long lastFlush, startNanos, busyNanos;
    private static long rows, blockRows;
    private static int endAt = -1;
    private static String lastP, lastInv, lastGather, lastGoal, lastProc, lastChatTop;
    private static Boolean lastPathing;
    private static float lastHp = -1;
    private static boolean wasDead;
    private static Object lastChat;
    private static Map<String, Integer> lastSkips = new TreeMap<>();
    private static final Map<BlockState, String> STATES = new IdentityHashMap<>();
    /** The recorded player's name, and every other player's seen in the world (opened to LAN): no row names those. */
    private static String own;
    private static final Set<String> others = ConcurrentHashMap.newKeySet();

    // ------------------------------------------------------------------------------------------------ settings

    private static String setting(String prop, String env, String def) {
        String v = System.getProperty(prop);
        if (v == null || v.isEmpty()) v = System.getenv(env);
        return v == null || v.isEmpty() ? def : v;
    }

    public static boolean enabled() {
        String v = setting("mcbc.record", "MCBC_RECORD", null);
        return v == null ? mcbc.GatherConfig.record : isOn(v);
    }

    /** Only a clear yes switches the recorder on. */
    public static boolean isOn(String v) {
        String s = v.trim().toLowerCase(java.util.Locale.ROOT);
        return s.equals("on") || s.equals("1") || s.equals("true") || s.equals("yes");
    }

    // ------------------------------------------------------------------------------------------------ start / stop

    /** A gathering run started (GatherRun.start). Opens a recording unless one is open (then it is just an event). */
    public static synchronized void gatherStart(Minecraft mc, String name, int[] origin, int[] size, Map<String, Integer> goal) {
        if (active) { endAt = -1; event("gather_start", name + " " + origin[0] + " " + origin[1] + " " + origin[2]); return; }
        if (!enabled()) return;
        MinecraftServer s = mc.getSingleplayerServer();
        if (s == null) { mcbc.McbcMod.event("recorder: not recording (needs singleplayer: block changes come from the integrated server)"); return; }
        try {
            radius2 = (int) Math.pow(Integer.parseInt(setting("mcbc.record.radius", "MCBC_RECORD_RADIUS", "64")), 2);
            String where = setting("mcbc.record.dir", "MCBC_RECORD_DIR", null);
            Path base = where != null ? Path.of(where) : net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("mcb-recordings");
            String n = setting("mcbc.record.name", "MCBC_RECORD_NAME",
                    LocalTime.now().format(DateTimeFormatter.ofPattern("HHmmss")) + "-" + name.replaceAll("[^\\w.-]", "_"));
            Path day = base.resolve(LocalDate.now().toString());
            Path dir = day.resolve(n);
            for (int i = 2; Files.exists(dir); i++) dir = day.resolve(n + "-" + i);
            Files.createDirectories(dir);
            file = dir.resolve("rec.tsv.gz");
            out = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(file), 1 << 16, true), StandardCharsets.UTF_8), 1 << 16);
        } catch (IOException | RuntimeException e) {
            mcbc.McbcMod.LOG.warn("[mcbc] recorder: could not open the recording", e);
            out = null;
            return;
        }
        server = s;
        tick = s.getTickCount();
        rows = blockRows = busyNanos = 0;
        startNanos = System.nanoTime();
        lastFlush = System.currentTimeMillis();
        lastP = lastInv = lastGather = lastGoal = lastProc = lastChatTop = null;
        lastPathing = null; lastHp = -1; wasDead = false; endAt = -1;
        lastSkips = new TreeMap<>();
        lastChat = topChat(mc);
        own = mc.player == null ? null : mc.player.getGameProfile().name();
        others.clear();
        if (s.getPlayerList() != null) seen(s.getPlayerList().getPlayers());
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("format", "mcbrec");
        h.put("version", 1);
        h.put("created", java.time.Instant.now().toString());
        h.put("wall_ms", System.currentTimeMillis());
        h.put("tick0", tick);
        h.put("mc", net.minecraft.SharedConstants.getCurrentVersion().name());
        h.put("mod", net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("mcb-client").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?"));
        h.put("run", name);
        h.put("origin", List.of(origin[0], origin[1], origin[2]));
        h.put("size", List.of(size[0], size[1], size[2]));
        h.put("radius", (int) Math.sqrt(radius2));
        h.put("goal", goal);
        line("H\t" + json(h));
        active = true;
        event("gather_start", name + " " + origin[0] + " " + origin[1] + " " + origin[2]);
        mcbc.McbcMod.event("recorder: recording to " + file);
    }

    /** Closes the recording (end of run + a few seconds, the server stopping, the JVM exiting). */
    public static synchronized void stop(String why) {
        if (!active) return;
        active = false;
        try {
            long ms = (System.nanoTime() - startNanos) / 1_000_000;
            line("E\t" + tick + "\tend\t" + why + " (rows " + rows + ", blocks " + blockRows + ", recorder busy " + busyNanos / 1_000_000 + " ms of " + ms + " ms)");
            out.close();
        } catch (IOException e) {
            mcbc.McbcMod.LOG.warn("[mcbc] recorder: close", e);
        }
        mcbc.McbcMod.event("recorder: closed " + file + " (" + why + ")");
        out = null;
        server = null;
    }

    public static void init() {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(Recorder::serverTick);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPING.register(s -> stop("server stopping"));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> stop("jvm exit"), "mcbc-recorder-exit"));
    }

    // ------------------------------------------------------------------------------------------------ writing

    private static synchronized void line(String s) {
        if (out == null) return;
        try {
            out.write(s);
            out.write('\n');
            rows++;
            long now = System.currentTimeMillis();
            if (now - lastFlush >= 1000) { out.flush(); lastFlush = now; }
        } catch (IOException e) {
            mcbc.McbcMod.LOG.warn("[mcbc] recorder: write failed, recording stopped", e);
            active = false;
            out = null;
        }
    }

    /** Flush what is buffered when the last flush is a second old (also when nothing new was written since). */
    private static synchronized void flushIfDue() {
        if (out == null) return;
        long now = System.currentTimeMillis();
        if (now - lastFlush < 1000) return;
        try { out.flush(); } catch (IOException e) { mcbc.McbcMod.LOG.warn("[mcbc] recorder: flush", e); }
        lastFlush = now;
    }

    /** An event row: kind and free text (tabs and newlines folded to spaces). */
    public static void event(String kind, String text) {
        if (!active) return;
        line("E\t" + tick + "\t" + kind + "\t" + clean(mcbc.Redact.names(mcbc.Redact.seed(text), others)));
    }

    private static void seen(List<ServerPlayer> ps) {
        for (ServerPlayer p : ps) if (!p.getScoreboardName().equals(own)) others.add(p.getScoreboardName());
    }

    /** Chat rows are this mod's lines and Baritone's only: the server's and other players' lines name people. */
    private static boolean recordsChat(GuiMessage m) {
        if (m.source() == GuiMessageSource.PLAYER) return false;
        String s = m.content().getString();
        return s.startsWith("[MCB] ") || s.startsWith("[Baritone] ");
    }

    private static String clean(String s) { return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' '); }

    static String state(BlockState s) {
        synchronized (STATES) {
            return STATES.computeIfAbsent(s, BlockStateParser::serialize);
        }
    }

    // ------------------------------------------------------------------------------------------------ the server side

    /** Cause context: set by the game-mode mixin while the server handles the player's break / use click. */
    static int ctxKind;   // 0 none, 1 break, 2 use
    static int cx, cy, cz;

    /** LevelChunk.setBlockState returned: a cell of a loaded chunk changed (server thread). */
    public static void blockChanged(ServerLevel level, int x, int y, int z, BlockState prev, BlockState now) {
        double dx = x + 0.5 - px, dz = z + 0.5 - pz;
        if (dx * dx + dz * dz > radius2) return;
        MinecraftServer s = server;
        if (s == null || level.getServer() != s) return;
        long t0 = System.nanoTime();
        String cause;
        if (ctxKind == 1) cause = x == cx && y == cy && z == cz ? "bot_break" : "bot_side";
        else if (ctxKind == 2) cause = prev.canBeReplaced() || prev.isAir() || !prev.getFluidState().isEmpty() && prev.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock ? "bot_place" : (x == cx && y == cy && z == cz ? "bot_use" : "bot_side");
        else if (!prev.getFluidState().isEmpty() || !now.getFluidState().isEmpty()) cause = "fluid";
        else if (now.isAir() && prev.getBlock() instanceof FallingBlock) cause = "fall_start";
        else if (prev.isAir() && now.getBlock() instanceof FallingBlock) cause = "fall_land";
        else if (now.isAir()) cause = "collapse";
        else cause = "env";
        String dim = level == s.overworld() ? "" : "\t" + level.dimension().identifier();
        line("B\t" + s.getTickCount() + "\t" + x + "\t" + y + "\t" + z + "\t" + state(now) + "\t" + state(prev) + "\t" + cause + dim);
        blockRows++;
        busyNanos += System.nanoTime() - t0;
    }

    private static void serverTick(MinecraftServer s) {
        if (!active || s != server) return;
        long t0 = System.nanoTime();
        tick = s.getTickCount();
        List<ServerPlayer> ps = s.getPlayerList().getPlayers();
        seen(ps);
        if (!ps.isEmpty()) {
            ServerPlayer p = ps.get(0);
            px = p.getX(); pz = p.getZ();
            int flags = (p.onGround() ? 1 : 0) | (p.isShiftKeyDown() ? 2 : 0) | (p.isSprinting() ? 4 : 0) | (p.onClimbable() ? 8 : 0)
                    | (p.isInWater() ? 16 : 0) | (p.isUnderWater() ? 32 : 0) | (breaking ? 64 : 0) | (p.isDeadOrDying() ? 128 : 0)
                    | (p.isSwimming() ? 256 : 0) | (p.isInLava() ? 512 : 0);
            Inventory inv = p.getInventory();
            String held = BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).getPath();
            String pr = String.format(java.util.Locale.ROOT, "%.3f\t%.3f\t%.3f\t%.1f\t%.1f\t%d\t%.1f\t%d\t%d\t%s",
                    p.getX(), p.getY(), p.getZ(), net.minecraft.util.Mth.wrapDegrees(p.getYRot()), p.getXRot(), flags, p.getHealth(),
                    p.getFoodData().getFoodLevel(), p.getAirSupply(), held);
            if (!pr.equals(lastP)) { line("P\t" + tick + "\t" + pr); lastP = pr; }
            float hp = p.getHealth();
            if (lastHp >= 0 && hp < lastHp) {
                var src = p.getLastDamageSource();
                event("hurt", String.format(java.util.Locale.ROOT, "%.1f -> %.1f %s", lastHp, hp, src == null ? "?" : src.getMsgId()));
            }
            lastHp = hp;
            boolean dead = p.isDeadOrDying();
            if (dead && !wasDead) event("death", p.getCombatTracker().getDeathMessage().getString());
            if (!dead && wasDead) event("respawn", String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f", p.getX(), p.getY(), p.getZ()));
            wasDead = dead;
            if (tick % 5 == 0 || lastInv == null) {
                TreeMap<String, Integer> m = new TreeMap<>();
                for (int i = 0; i < inv.getContainerSize(); i++) {
                    ItemStack st = inv.getItem(i);
                    if (!st.isEmpty()) m.merge(BuiltInRegistries.ITEM.getKey(st.getItem()).getPath(), st.getCount(), Integer::sum);
                }
                StringBuilder sb = new StringBuilder();
                for (var e : m.entrySet()) { if (sb.length() > 0) sb.append(' '); sb.append(e.getKey()).append(':').append(e.getValue()); }
                String iv = sb.toString();
                if (!iv.equals(lastInv)) { line("I\t" + tick + "\t" + iv); lastInv = iv; }
            }
        }
        if (tick % 100 == 0) line("W\t" + tick + "\t" + System.currentTimeMillis());
        flushIfDue();
        busyNanos += System.nanoTime() - t0;
        if (endAt >= 0 && tick >= endAt) stop("run ended");
    }

    // ------------------------------------------------------------------------------------------------ the client side

    /** Every client tick (Driver.preTick): what the bot thinks it is doing, Baritone, chat, builder skips. */
    public static void clientTick(Minecraft mc) {
        if (!active) return;
        long t0 = System.nanoTime();
        breaking = mc.gameMode != null && mc.gameMode.isDestroying();
        String g = mcbc.gather.GatherRun.recState();
        if (g != null && !g.equals(lastGather)) {
            String[] a = g.split("\t", -1), b = lastGather == null ? new String[a.length] : lastGather.split("\t", -1);
            if (!a[0].equals(b[0])) event("state", a[0]);
            if (!a[1].equals(b[1])) event("phase", a[1]);
            if (!a[2].equals(b[2])) event("round", a[2]);
            lastGather = g;
            if (a[0].equals("DONE") && endAt < 0) endAt = tick + 200;
        }
        if (g == null && lastGather != null && endAt < 0) endAt = tick + 200;
        if (mcbc.Baritones.present()) {
            try {
                String[] b = RecBaritone.poll();
                if (!b[0].equals(lastGoal)) { event("bari_goal", b[0]); lastGoal = b[0]; }
                boolean path = b[1].equals("1");
                if (lastPathing == null || path != lastPathing) { event("bari_path", path ? "pathing" : "idle"); lastPathing = path; }
                if (!b[2].equals(lastProc)) { event("bari_proc", b[2]); lastProc = b[2]; }
            } catch (RuntimeException | LinkageError e) {
                // a Baritone without these calls: leave it out
            }
        }
        // chat: new lines are added at the top of the list
        Object top = topChat(mc);
        if (top != null && top != lastChat) {
            List<?> l = chatList(mc);
            java.util.ArrayList<String> fresh = new java.util.ArrayList<>();
            for (Object o : l) { if (o == lastChat) break; if (o instanceof GuiMessage m && recordsChat(m)) fresh.add(m.content().getString()); if (fresh.size() > 50) break; }
            for (int i = fresh.size() - 1; i >= 0; i--) event("chat", fresh.get(i));
            lastChat = top;
        }
        Map<String, Integer> sk = mcbc.GatherBridge.skipReasons();
        if (sk != null && !sk.equals(lastSkips)) {
            for (var e : sk.entrySet()) {
                int d = e.getValue() - lastSkips.getOrDefault(e.getKey(), 0);
                if (d > 0) event("skip", e.getKey() + " +" + d);
            }
            lastSkips = new TreeMap<>(sk);
        }
        busyNanos += System.nanoTime() - t0;
    }

    private static java.lang.reflect.Field chatField;

    private static List<?> chatList(Minecraft mc) {
        try {
            Object chat = mc.gui.hud.getChat();
            if (chatField == null) { chatField = chat.getClass().getDeclaredField("allMessages"); chatField.setAccessible(true); }
            return chatField.get(chat) instanceof List<?> l ? l : List.of();
        } catch (ReflectiveOperationException e) {
            return List.of();
        }
    }

    private static Object topChat(Minecraft mc) {
        try {
            List<?> l = chatList(mc);
            return l.isEmpty() ? null : l.get(0);
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------------------------------------ tiny JSON

    static String json(Object o) {
        if (o == null) return "null";
        if (o instanceof Number || o instanceof Boolean) return o.toString();
        if (o instanceof Map<?, ?> m) {
            StringBuilder sb = new StringBuilder("{");
            for (var e : m.entrySet()) { if (sb.length() > 1) sb.append(','); sb.append(json(String.valueOf(e.getKey()))).append(':').append(json(e.getValue())); }
            return sb.append('}').toString();
        }
        if (o instanceof List<?> l) {
            StringBuilder sb = new StringBuilder("[");
            for (Object v : l) { if (sb.length() > 1) sb.append(','); sb.append(json(v)); }
            return sb.append(']').toString();
        }
        String s = o.toString();
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') sb.append('\\').append(c);
            else if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
            else sb.append(c);
        }
        return sb.append('"').toString();
    }
}
