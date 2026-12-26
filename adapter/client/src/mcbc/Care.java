package mcbc;

import java.util.LinkedHashMap;
import java.util.Map;
import mcb.bot.Builder;
import mcb.bot.Grid;
import mcb.bot.KitPicker;
import mcb.bot.Rules;
import mcb.build.ItemInfo;
import mcb.build.Site;
import mcb.build.StateInfo;
import mcb.build.Target;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * The builder's own fight (MCB_FIGHT) and meal (MCB_EAT) while a gathering run has the player: Baritone walks and
 * mines then, the builder's loop does not run, and a bot with a zombie beside it chopped on until it was dead. The run asks
 * {@link #tick} before anything else; when a mob is worth a fight or a meal is due, a {@link Builder} on a small grid round the
 * player gets the controls, on a thread of its own as in a {@link Job}, until it is done. Nothing here decides about a fight:
 * that is {@link Builder#careFight}. Only in a survival launch ({@link Config#survivalLaunch}).
 */
public final class Care {
    /** Half the width of the grid round the player, and how far it goes up and down. */
    private static final int R = 9, UP = 6, DOWN = 5;
    /** A hostile mob within this many blocks is worth asking the builder about (its creeper distance, 7, and one more). */
    private static final double LOOK = 8;

    private static Care current;
    /** The last fight's builder (which mobs it gave up on), and when it ended (client ticks). */
    private static Builder lastFight;
    private static long now, lastEnd;
    /** The player's health at the last look, and when it last fell. */
    private static float lastHealth;
    private static long hurtAt = -1;
    /** No meal before this tick: the last one brought nothing (tried again after 10 s, so that whoever waits for it can give up). */
    private static long mealAfter;
    private static long noChargeUntil;
    /** For the run's log and the tests. */
    public static int fights, meals;

    private final Minecraft mc = Minecraft.getInstance();
    private final LocalClient client = new LocalClient(mc);
    private final BotInput input = new BotInput();
    private final boolean meal;
    /** Dig in and stay until this says so (null: a fight or a meal); and how that went. */
    private java.util.function.BooleanSupplier out;
    private volatile String shut;
    /** Go for the archer that shoots at the player. */
    private boolean charge;
    static final int CHARGE_MAX = 500;
    private final float health0;
    private final int food0;
    private Builder builder;
    private Thread thread;
    private volatile boolean finished;
    private volatile Throwable crash;
    private int waited;
    private boolean started, late;
    private final long from = now;

    private Care(boolean meal) { this.meal = meal; health0 = mc.player.getHealth(); food0 = mc.player.getFoodData().getFoodLevel(); }

    public static boolean on() { return Config.survivalLaunch; }
    static LocalClient hands() { Care c = current; return c != null && c.started && !c.finished ? c.client : null; }
    public static boolean busy() { return current != null; }

    /**
     * Every client tick of the run, before its own step. True: care has the player now, the run does nothing in this tick.
     * @param standing Baritone does not steer any more (it was asked to pause; a jump is finished first)
     */
    public static boolean tick(Minecraft mc, boolean standing, java.util.function.Consumer<String> note) {
        now++;
        if (!on()) return false;
        float hp = mc.player.getHealth();
        if (hp < lastHealth - 0.01f) hurtAt = now;
        lastHealth = hp;
        Care c = current;
        if (c == null) {
            c = due(mc);
            if (c == null) return false;
            current = c;
        }
        if (!c.started) {
            if (!standing && ++c.waited < 20) return true;
            c.start();
        }
        if (c.step()) return true;
        c.end(note);
        return false;
    }

    /** What the player wears and holds now is enough for a horde ({@link mcb.gather.HordeGear#sufficient}). */
    public static boolean sufficient(net.minecraft.world.entity.player.Player p) {
        int protection = 0;
        for (var s : new net.minecraft.world.entity.EquipmentSlot[] {net.minecraft.world.entity.EquipmentSlot.HEAD, net.minecraft.world.entity.EquipmentSlot.CHEST, net.minecraft.world.entity.EquipmentSlot.LEGS, net.minecraft.world.entity.EquipmentSlot.FEET})
            for (var e : p.getItemBySlot(s).getEnchantments().entrySet()) if (e.getKey().is(net.minecraft.world.item.enchantment.Enchantments.PROTECTION)) protection += e.getIntValue();
        double weapon = 1;
        boolean eats = p.getFoodData().getFoodLevel() >= 18;
        for (int i = 0; i < 36; i++) {
            net.minecraft.world.item.ItemStack s = p.getInventory().getItem(i);
            if (s.isEmpty()) continue;
            eats |= food(s.getItem());
            if (!s.is(net.minecraft.tags.ItemTags.SWORDS) && !s.is(net.minecraft.tags.ItemTags.AXES) || s.isDamageableItem() && s.getMaxDamage() - s.getDamageValue() <= 10) continue;
            weapon = Math.max(weapon, strike(s));
        }
        return mcb.gather.HordeGear.sufficient(p.getHealth(), p.getArmorValue(), p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS), protection, weapon, eats);
    }

    /** The damage of one full strike with this item in the main hand (without enchantments). */
    private static double strike(net.minecraft.world.item.ItemStack s) {
        double[] d = {1};
        s.forEachModifier(net.minecraft.world.entity.EquipmentSlot.MAINHAND, (a, m) -> { if (a.is(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE) && m.operation() == net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE) d[0] += m.amount(); });
        return d[0];
    }

    /** An open menu is worth shutting: a mob the fight would strike, or one that has just hurt the player. A mob near that
     *  nothing can be done about (walled in, out of reach) shut the furnace again and again, for good. */
    public static boolean menuInTheWay(Minecraft mc) { return hurtAt >= 0 && now - hurtAt < 40 || new Care(false).planner().wouldFight(); }

    /** Where the nearest hostile mob within r blocks stands; null: none. */
    public static BlockPos nearest(Minecraft mc, double r) {
        Entity best = null;
        for (Entity e : mc.level.entitiesForRendering())
            if (e instanceof Enemy && e.isAlive() && e.distanceTo(mc.player) <= r && (best == null || e.distanceTo(mc.player) < best.distanceTo(mc.player))) best = e;
        return best == null ? null : best.blockPosition();
    }

    /** Hostile mobs within r blocks of the player. */
    public static int mobs(Minecraft mc, double r) {
        int n = 0;
        for (Entity e : mc.level.entitiesForRendering()) if (e instanceof Enemy && e.isAlive() && e.distanceTo(mc.player) <= r) n++;
        return n;
    }

    /** The player carries what closes a hole ({@link Builder#hasLid}). */
    public static boolean hasLid() { return new Care(false).planner().hasLid(); }

    /** The nearest cell with a place for a hole under it, the one the player stands in first; null: none within 7 blocks. */
    public static BlockPos hole(Minecraft mc) {
        BlockPos at = mc.player.blockPosition();
        int[] h = new Care(false).planner().holeNear(at.getX(), at.getY(), at.getZ(), 7);
        return h == null ? null : new BlockPos(h[0], h[1], h[2]);
    }

    /** An archer that has the player in its sight, when the player was hit in the last two seconds; null: none. */
    public static BlockPos archer(Minecraft mc) {
        if (hurtAt < 0 || now - hurtAt >= 40 || current != null || mobs(mc, 16) == 0) return null;
        double[] a = new Care(false).planner().archer();
        return a == null ? null : BlockPos.containing(a[0], a[1], a[2]);
    }

    /** Go for the archer that shoots at the player: with enough health (without a weapon it needs more: by hand it takes 20 blows). False: not now. */
    public static boolean charge(Minecraft mc) {
        if (!on() || current != null || now < noChargeUntil || mc.player.getHealth() <= Builder.CHARGE_HP + 2) return false;
        Care c = new Care(false);
        c.builder = c.planner();
        if (c.builder.swordItem < 0 && mc.player.getHealth() < Builder.CHARGE_HP_BARE || c.builder.archer() == null) return false;
        c.charge = true;
        current = c;
        return true;
    }

    /** Dig in where the player stands and stay there until {@code out}; asked for by the run, with nothing else going on. False: no place for it here. */
    public static boolean shutIn(java.util.function.BooleanSupplier out) {
        if (!on() || current != null) return false;
        Care c = new Care(false);
        c.out = out;
        c.builder = c.planner();
        BlockPos at = c.mc.player.blockPosition();
        String no = c.builder.holeProblem(at.getX(), at.getY(), at.getZ());
        if (no != null) return false;
        current = c;
        return true;
    }

    private static int prey = -1;
    /** Strike this animal as soon as it is within reach (the builder's fight, as against a mob); -1: no more. */
    public static void hunt(int entity) { prey = entity; }

    /** What is due now, or null. Cheap unless a hostile mob is close. */
    private static Care due(Minecraft mc) {
        var p = mc.player;
        if (p.isDeadOrDying() || mc.gui.screen() != null) return null;
        boolean near = false;
        for (Entity e : mc.level.entitiesForRendering()) if ((e instanceof Enemy || e.getId() == prey) && e.isAlive() && e.distanceTo(p) <= LOOK) { near = true; break; }
        if (near) {
            Care c = new Care(false);
            c.builder = c.planner();
            if (c.builder.fightDue()) return c;
        }
        // (a meal needs a second and a half on the ground)
        if (now % 10 == 0 && now >= mealAfter && p.onGround() && !p.isShiftKeyDown() && (p.getFoodData().getFoodLevel() <= 14 || p.getFoodData().getFoodLevel() < 20 && p.getHealth() < 20)) {
            Care c = new Care(true);
            c.builder = c.planner();
            if (c.builder.mealDue()) return c;
        }
        return null;
    }

    /** A builder with nothing to build, on the land round the player. */
    private Builder planner() {
        StateInfo.init();
        ClientLevel level = mc.level;
        BlockPos at = mc.player.blockPosition();
        int y0 = Math.max(level.getMinY(), at.getY() - DOWN), y1 = Math.min(level.getMaxY(), at.getY() + UP), n = 2 * R + 1;
        int stone = Block.getId(Blocks.STONE.defaultBlockState());
        Grid.Outside world = (x, y, z) -> {
            if (!LocalClient.loaded(level, x, z)) return stone;
            int id = Block.getId(level.getBlockState(new BlockPos(x, y, z)));
            return StateInfo.air[id] ? 0 : id;
        };
        client.prey = prey;
        Target nothing = new Target(new mcb.schem.Schem(1, 1, 1, new char[1]));
        int oy = Math.max(y0 + 1, at.getY());
        Grid g = new Grid(at.getX(), oy, at.getZ(), 1, 1, 1, new char[1], at.getX() - R, y0, at.getZ() - R, n, n, y1 - y0 + 1, Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), false);
        g.outside = world;
        for (int y = y0; y <= y1; y++) for (int z = at.getZ() - R; z <= at.getZ() + R; z++) for (int x = at.getX() - R; x <= at.getX() + R; x++) g.cur[g.idx(x, y, z)] = (char) world.get(x, y, z);
        Map<Integer, Integer> have = new LinkedHashMap<>();
        Builder b = new Builder(client, g, new Site(nothing, at.getX(), oy, at.getZ(), have), new ClientOracle(client), Rules.client(Config.maxFall16));
        b.maxTicks = Long.MAX_VALUE;
        Job.addFoods(b.foods);
        KitPicker.Kit kit = b.pickKit();
        b.bareHands = b.backStep = true;
        b.chase = prey >= 0 && mobs(mc, LOOK) == 0;
        if (kit.sword < 0) b.swordItem = KitPicker.weapon(kit);
        // (a mob it gave up on is left alone for a while, but not one that strikes)
        if (lastFight != null && hurtAt < lastEnd) b.rememberFights(lastFight, now - lastEnd);
        if (lastFight != null) b.carryHiss(lastFight, now - lastEnd);
        return b;
    }

    /** No sword: the axe hits hardest, then the pickaxe and the shovel; none: -1, what the hand holds. */
    private void start() {
        started = true;
        client.clearChanges();
        client.takeLoadedChunks();
        // (the land may have changed while Baritone finished its step)
        builder = planner();
        mc.player.input = input;
        thread = new Thread(this::run, "MCB care");
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        try {
            client.awaitFirstTurn();
            if (out != null) shut = builder.shutIn(out);
            else if (charge) shut = builder.charge(CHARGE_MAX);
            else if (meal) builder.careMeal();
            else builder.careFight();
        } catch (LocalClient.Stop s) {
            // (the run ended or the player took over)
        } catch (Throwable t) {
            crash = t;
        } finally {
            finished = true;
            client.finish();
        }
    }

    /** One tick of the builder's thread, as {@link Job#mainTick}; false: it is done. */
    private boolean step() {
        if (finished) return false;
        if (mc.player != client.player || mc.player.isDeadOrDying()) { halt(); return false; }
        if (!late) client.giveTurn();
        boolean back;
        try { back = client.awaitTurn(late ? 0 : Config.maxThinkMs); } catch (InterruptedException e) { back = false; }
        late = !back;
        if (late) { input.release(); Driver.clearClicks(); return true; }
        if (finished) return false;
        apply(client.frame);
        return true;
    }

    private void apply(LocalClient.Frame f) {
        var p = mc.player;
        if (p.input != input) p.input = input;
        input.forward = f.forward; input.back = f.back; input.left = f.left; input.right = f.right;
        input.jump = f.jump; input.sneak = f.sneak; input.sprint = f.sprint;
        float yaw = p.getYRot() + net.minecraft.util.Mth.wrapDegrees(f.yaw - p.getYRot());
        p.setYRot(yaw);
        p.setXRot(f.pitch);
        p.setYHeadRot(yaw);
        boolean screen = mc.gui.screen() != null;
        if (f.slot >= 0 && !screen && f.slot != p.getInventory().getSelectedSlot()) p.getInventory().setSelectedSlot(f.slot);
        if (f.closeScreen) {
            if (screen || p.containerMenu != p.inventoryMenu) p.closeContainer();
        } else if (f.openInventory && !screen) {
            mc.gui.setScreen(new net.minecraft.client.gui.screens.inventory.InventoryScreen(p));
        } else if (f.slotClick != null && (screen || p.containerMenu != p.inventoryMenu)) {
            mc.gameMode.handleContainerInput(p.containerMenu.containerId, f.slotClick[0], f.slotClick[1], net.minecraft.world.inventory.ContainerInput.values()[f.slotClick[2]], p);
        }
        if (!screen) Driver.setClicks(f); else Driver.clearClicks();
    }

    private void halt() {
        client.stopAsked = true;
        if (thread != null && thread.isAlive()) {
            if (!late) client.giveTurn();
            try { thread.join(3000); } catch (InterruptedException ignored) { }
        }
        finished = true;
    }

    private void end(java.util.function.Consumer<String> note) {
        current = null;
        input.release();
        Driver.clearClicks();
        var p = mc.player;
        if (p != null) {
            if (p.input == input) p.input = new KeyboardInput(mc.options);
            if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen) p.closeContainer();
        }
        if (started && !meal && out == null) { lastFight = builder; lastEnd = now; }
        if (started && meal && p != null && p.getFoodData().getFoodLevel() <= food0) mealAfter = now + 200;
        // (no way to it from here: the next tick it tried again, and again, standing still under its fire; arrows were 83 of 155 night deaths)
        if (charge && "no way to it".equals(shut)) noChargeUntil = now + 200;
        if (crash != null) McbcMod.LOG.error("[mcbc] care", crash);
        if (!started || p == null || note == null) return;
        String how = String.format(java.util.Locale.ROOT, "%d ticks, health %.1f -> %.1f, food %d -> %d", now - from, health0, p.getHealth(), food0, p.getFoodData().getFoodLevel());
        if (crash != null) note.accept("  care broke off: " + crash);
        else if (out != null) note.accept(shut == null ? "  shut in and out again (" + how + ")" : "  could not shut itself in: " + shut + " (" + how + ")");
        else if (charge) note.accept((shut == null ? "  went for an archer" : "  went for an archer, broke off: " + shut) + " (" + how + ")");
        else if (meal) { meals++; note.accept("  ate (" + how + ")"); }
        else { fights++; note.accept("  fought (" + how + ")"); }
    }

    /** The run is over, or the player has the controls: the player is let go at once. */
    public static void stop() {
        Care c = current;
        if (c == null) return;
        if (c.started) c.halt();
        c.end(null);
    }

    private static final java.util.Set<Integer> FOODS = new java.util.HashSet<>();
    /** What the bot eats (the builder's list). */
    public static boolean food(net.minecraft.world.item.Item i) {
        if (FOODS.isEmpty()) Job.addFoods(FOODS);
        return FOODS.contains(net.minecraft.world.item.Item.getId(i));
    }

    /** A new run: nothing is remembered. */
    public static void forget() { stop(); lastFight = null; prey = -1; lastHealth = 0; hurtAt = -1; mealAfter = noChargeUntil = 0; fights = meals = 0; }
}
