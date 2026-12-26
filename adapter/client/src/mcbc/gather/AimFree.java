package mcbc.gather;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Aim-free breaking for gathering (0.9.9): a block the gatherer means to break is broken from where the bot stands, with
 * no regard for where the crosshair rests.
 *
 * <p>Baritone breaks by holding the attack button and letting the vanilla client break what the crosshair is on. A bot
 * that bobs in water (Baritone holds jump there) has its crosshair slip to the block above or beside the one it means
 * (seen in recordings), and a slipped crosshair means a restarted break (or, with the crosshair on
 * nothing, an abort packet). The vanilla server never looks at where the player faces: a break or a use packet is
 * accepted when the block is within block-interaction range (+1) (ServerGamePacketListenerImpl.handleUseItemOn,
 * ServerPlayerGameMode.handleBlockBreakAction in 26.2; a use also wants the hit point within ~1 block of the block's
 * centre), so the client may as well say which block it means. Here, once per tick before the vanilla key handling:
 * <ul>
 * <li>the target is the dig block of gathering's own dig step, else the first block Baritone's current movement has to
 *     break (the first of its positionsToBreak that cannot be walked through);</li>
 * <li>within reach of the eye, the vanilla client's hit result is replaced by a hit on that block (the face towards the
 *     eye) and (for the dig step, the attack is held too (attackArg); Baritone's own break is left to Baritone's click, so only a click it makes lands on the right block);</li>
 * <li>(GroundHold) standing in shallow water with the target in reach from the floor, the jump Baritone holds in water is
 *     let go: the bot stands on the bottom, which breaks 5x faster than bobbing (off the ground) and keeps the eyes out
 *     of the water in 1-block water.</li>
 * </ul>
 * {@code -Dmcbc.aimFree=off} (or MCBC_AIM_FREE=off) turns all of it off; {@code -Dmcbc.groundHold=off} only the last part.
 */
public final class AimFree {
    private AimFree() { }

    public static final boolean ON = !"off".equalsIgnoreCase(System.getProperty("mcbc.aimFree", System.getenv().getOrDefault("MCBC_AIM_FREE", "on")));
    public static final boolean GROUND = ON && !"off".equalsIgnoreCase(System.getProperty("mcbc.groundHold", System.getenv().getOrDefault("MCBC_GROUND_HOLD", "on")));

    /** The block gathering's own dig step breaks: named by GatherRun every tick it digs, taken (set null) by {@link #apply}. */
    public static volatile BlockPos digTarget;

    /** This tick: the vanilla attack is to be held (the target is in reach). */
    private static boolean holding;
    private static BlockPos target;
    private static boolean groundOk;
    /** Counters for the recording/notes. */
    public static long substitutions, jumpsHeld;

    private static String cur0(Minecraft mc) { return mc.hitResult instanceof BlockHitResult b && b.getType() == HitResult.Type.BLOCK ? b.getBlockPos().toShortString() : "nothing"; }

    /** The attack counts as held ({@link #attackArg}). */
    public static boolean holding() { return holding; }

    /** The argument of handleKeybinds' continueAttack(down): the dig step's held attack counts as the button held. */
    public static boolean attackArg(boolean down) { return down || holding; }

    /** Minecraft.handleKeybinds HEAD. */
    public static void apply(Minecraft mc) {
        holding = false;
        target = null;
        groundOk = false;
        if (!ON) return;
        GatherRun run = GatherRun.current;
        LocalPlayer p = mc.player;
        boolean nether = NetherRun.running();
        BlockPos t = digTarget;
        digTarget = null;   // (a step that is dropped, by a pause or by lava near the bot, does not get to clear it)
        // (the block put down for stripping is taken back also when the run is paused or over)
        // (ConcreteAction.cleaning: a stopped or paused run still mines back the one block it put down)
        if (!nether && (run == null || run.state() != GatherRun.State.RUNNING) && !ConcreteAction.cleaning() && !StripYard.leftover(t) || p == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null) return;
        // (Baritone's own break: only while it clicks. When it does not, it has not chosen its tool or is not breaking that
        // block yet, and its BlockBreakHelper resets a break on every tick it does not click: holding the attack ourselves
        // then broke by hand for minutes, or never. Seen: 80 s on one ice block with an empty hand.)
        boolean own = t != null;
        if (t == null && mcbc.Baritones.present() && Bar.clicking()) t = Bar.target(mc);
        if (t == null) return;
        Vec3 eye = p.getEyePosition();
        BlockHitResult hit = hitOn(mc, t, eye);
        if (hit == null) return;
        target = t;
        holding = own;
        if (!(mc.hitResult instanceof BlockHitResult cur && cur.getType() == HitResult.Type.BLOCK && cur.getBlockPos().equals(t))) {
            mc.hitResult = hit;
            if (substitutions++ % 100 == 0) mcbc.McbcMod.event("aimfree: crosshair on " + (cur0(mc)) + ", breaking " + t.toShortString() + " (substitution " + substitutions + ")");
        }
        if (GROUND) groundOk = reachableFromFloor(mc, p, t);
    }

    /** LocalPlayer.aiStep HEAD, after Baritone's tick has set its inputs: stand on the bottom instead of bobbing. */
    public static void beforeAiStep(LocalPlayer p) {
        if (!GROUND || !groundOk || target == null || !p.isInWater()) return;
        if (!mcbc.Baritones.present()) return;
        if (Bar.releaseJump() && jumpsHeld++ % 100 == 0) mcbc.McbcMod.event("groundhold: jump let go in shallow water at " + p.blockPosition().toShortString() + " (" + jumpsHeld + ")");
    }

    /** A hit on block t from the eye: the face towards the eye, the point of it nearest the eye; null when out of reach. */
    static BlockHitResult hitOn(Minecraft mc, BlockPos t, Vec3 eye) {
        var level = mc.level;
        var st = level.getBlockState(t);
        if (st.isAir() || !st.getFluidState().isEmpty() && st.getCollisionShape(level, t).isEmpty()) return null;
        double range = mc.player.blockInteractionRange() - 0.3;
        AABB box = new AABB(t);
        double dx = Math.max(Math.max(box.minX - eye.x, 0), eye.x - box.maxX);
        double dy = Math.max(Math.max(box.minY - eye.y, 0), eye.y - box.maxY);
        double dz = Math.max(Math.max(box.minZ - eye.z, 0), eye.z - box.maxZ);
        if (dx * dx + dy * dy + dz * dz > range * range) return null;
        double cx = t.getX() + 0.5, cy = t.getY() + 0.5, cz = t.getZ() + 0.5;
        double ex = eye.x - cx, ey = eye.y - cy, ez = eye.z - cz;
        Direction face;
        double ax = Math.abs(ex), ay = Math.abs(ey), az = Math.abs(ez);
        if (ay >= ax && ay >= az) face = ey > 0 ? Direction.UP : Direction.DOWN;
        else if (ax >= az) face = ex > 0 ? Direction.EAST : Direction.WEST;
        else face = ez > 0 ? Direction.SOUTH : Direction.NORTH;
        double px = Math.min(Math.max(eye.x, box.minX + 0.05), box.maxX - 0.05);
        double py = Math.min(Math.max(eye.y, box.minY + 0.05), box.maxY - 0.05);
        double pz = Math.min(Math.max(eye.z, box.minZ + 0.05), box.maxZ - 0.05);
        switch (face) {
            case UP -> py = box.maxY;
            case DOWN -> py = box.minY;
            case EAST -> px = box.maxX;
            case WEST -> px = box.minX;
            case SOUTH -> pz = box.maxZ;
            default -> pz = box.minZ;
        }
        return new BlockHitResult(new Vec3(px, py, pz), face, t, false);
    }

    /** Is t within reach of an eye at the top of the floor under the player (a solid block at most 2 below the feet)? */
    private static boolean reachableFromFloor(Minecraft mc, LocalPlayer p, BlockPos t) {
        var level = mc.level;
        BlockPos feet = p.blockPosition();
        int floor = Integer.MIN_VALUE;
        for (int d = 0; d <= 2; d++) {
            BlockPos q = feet.below(d);
            var s = level.getBlockState(q);
            if (s.getFluidState().isEmpty() && !s.getCollisionShape(level, q).isEmpty()) { floor = q.getY() + 1; break; }
        }
        if (floor == Integer.MIN_VALUE) return false;
        // standing on that floor, the body must not be under water: 1-block-deep water (the surface within a block of the floor)
        if (!level.getFluidState(new BlockPos(feet.getX(), floor + 1, feet.getZ())).isEmpty()) return false;
        Vec3 eye = new Vec3(p.getX(), floor + p.getEyeHeight(net.minecraft.world.entity.Pose.STANDING), p.getZ());
        double range = p.blockInteractionRange() - 0.5;
        AABB box = new AABB(t);
        double dx = Math.max(Math.max(box.minX - eye.x, 0), eye.x - box.maxX);
        double dy = Math.max(Math.max(box.minY - eye.y, 0), eye.y - box.maxY);
        double dz = Math.max(Math.max(box.minZ - eye.z, 0), eye.z - box.maxZ);
        return dx * dx + dy * dy + dz * dz <= range * range;
    }

    /** Everything that touches Baritone classes (loaded only when Baritone is there). */
    static final class Bar {
        private static java.lang.reflect.Field toBreakField;
        private static boolean lookedUp;

        static BlockPos target(Minecraft mc) {
            try {
                var b = baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone();
                var cur = b.getPathingBehavior().getCurrent();
                if (cur == null || cur.getPath() == null) return null;
                var ms = cur.getPath().movements();
                int i = cur.getPosition();
                if (i < 0 || i >= ms.size()) return null;
                var arr = toBreak(ms.get(i));
                if (arr == null) return null;
                var level = mc.level;
                for (var q : arr) {
                    var s = level.getBlockState(q);
                    if (s.isAir() || !s.getFluidState().isEmpty() && s.getCollisionShape(level, q).isEmpty()) continue;
                    if (s.getCollisionShape(level, q).isEmpty()) continue;   // walked through (plants, vines...)
                    return q.immutable();
                }
                return null;
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }

        /** The blocks a movement has to break (its positionsToBreak: the names are obfuscated), or null. */
        static baritone.api.utils.BetterBlockPos[] toBreak(Object m) throws IllegalAccessException {
            if (!lookedUp) {
                lookedUp = true;
                // (not a static one: MovementParkour has an empty array of its own)
                for (Class<?> c = m.getClass(); c != null && toBreakField == null; c = c.getSuperclass())
                    for (var f : c.getDeclaredFields())
                        if (f.getType() == baritone.api.utils.BetterBlockPos[].class && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) { f.setAccessible(true); toBreakField = f; break; }
            }
            return toBreakField == null ? null : (baritone.api.utils.BetterBlockPos[]) toBreakField.get(m);
        }

        static boolean clicking() {
            try { return baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone().getInputOverrideHandler().isInputForcedDown(baritone.api.utils.input.Input.CLICK_LEFT); }
            catch (RuntimeException e) { return false; }
        }

        /** Let go of the jump Baritone holds; true when it was held. */
        static boolean releaseJump() {
            var h = baritone.api.BaritoneAPI.getProvider().getPrimaryBaritone().getInputOverrideHandler();
            if (!h.isInputForcedDown(baritone.api.utils.input.Input.JUMP)) return false;
            h.setInputForceState(baritone.api.utils.input.Input.JUMP, false);
            return true;
        }
    }
}
