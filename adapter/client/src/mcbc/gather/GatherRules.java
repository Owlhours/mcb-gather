package mcbc.gather;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The client side of the may-break rule ({@link mcb.gather.GatherRules}):
 * the world answers come from the game here. Used by OwnWalk's digging legs.
 */
final class GatherRules {
    private GatherRules() { }

    /** The rule (core mcb.gather.GatherRules: natural, not guarded, not a container, not the build), answered from the game here. */
    private static final mcb.gather.GatherRules RULE = new mcb.gather.GatherRules(new mcb.gather.GatherRules.World() {
        @Override public String block(int x, int y, int z) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null) return "air";
            return net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(mc.level.getBlockState(new BlockPos(x, y, z)).getBlock()).getPath();
        }
        @Override public boolean guarded(int x, int y, int z) { return BaseGuard.refusesBreak(new BlockPos(x, y, z)); }   // (what BaseGuard.allowsBreak refuses: the base's height range, a standing build, what is built beside an unreached container)
        @Override public boolean inBuild(int x, int y, int z) { return false; }   // (ofBuild asks the schematic itself)
    }, null);

    /** May the block at (x,y,z) be broken by the walker? The rule, plus: not liquid, breakable. */
    static boolean mayBreak(int x, int y, int z) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return false;
        BlockPos p = new BlockPos(x, y, z);
        BlockState s = mc.level.getBlockState(p);
        if (!s.getFluidState().isEmpty() || s.getDestroySpeed(mc.level, p) < 0) return false;
        return !ofBuild(x, y, z, s) && RULE.mayBreak(x, y, z);
    }

    /** A block of the running gather's build that stands already, where the schematic wants it: its walls are no way through. */
    private static boolean ofBuild(int x, int y, int z, BlockState s) {
        GatherRun r = GatherRun.current;
        if (r == null || r.schem == null || r.origin == null) return false;
        int bx = x - r.origin.getX(), by = y - r.origin.getY(), bz = z - r.origin.getZ();
        if (bx < 0 || by < 0 || bz < 0 || bx >= r.schem.sx || by >= r.schem.sy || bz >= r.schem.sz) return false;
        return net.minecraft.world.level.block.Block.stateById(r.schem.ids[r.schem.index(bx, by, bz)]).is(s.getBlock());
    }

    private static int logged;
    private static int refuse(String why, int x, int y, int z) {
        if ((Boolean.getBoolean("mcbc.verbose") || "verbose".equalsIgnoreCase(System.getProperty("mcbc.ownWalk", ""))) && logged++ < 40) mcbc.McbcMod.LOG.info("[ownwalk] may not dig {},{},{}: {}", x, y, z, why);
        return -1;
    }

    static int mineTicks(int x, int y, int z) {
        int t = plainTicks(x, y, z);
        // (natural ground beside an unreached container: only when there is no other way)
        return t > 0 && BaseGuard.chestCovers(x, y, z) ? t * 100 : t;
    }

    private static int plainTicks(int x, int y, int z) {
        if (!mayBreak(x, y, z)) {
            BaseGuard g = BaseGuard.active();
            Minecraft m = Minecraft.getInstance();
            boolean own = m.level != null && ofBuild(x, y, z, m.level.getBlockState(new BlockPos(x, y, z)));
            return refuse(own ? "part of the build" : String.valueOf(RULE.why(x, y, z)), x, y, z);
        }
        Minecraft mc = Minecraft.getInstance();
        BlockPos p = new BlockPos(x, y, z);
        BlockState s = mc.level.getBlockState(p);
        // what falls or flows into the hole it makes: a gravity block above, a liquid beside or above
        BlockState above = mc.level.getBlockState(p.above());
        // a gravity block above falls into the hole (sand, gravel): dug again on the way, so it costs time and is not refused
        boolean falls = above.getBlock() instanceof net.minecraft.world.level.block.FallingBlock;
        for (net.minecraft.core.Direction d : net.minecraft.core.Direction.values()) {
            var fs = mc.level.getFluidState(p.relative(d));
            if (!fs.isEmpty()) return refuse("liquid beside", x, y, z);
        }
        float speed = 1.0f;
        for (int i = 0; i < 36; i++) speed = Math.max(speed, mc.player.getInventory().getItem(i).getDestroySpeed(s));
        float hard = s.getDestroySpeed(mc.level, p);
        // (the game: 30 with a tool that gets the drop, 100 without one - stone by hand takes 150 ticks, not 45)
        boolean right = !s.requiresCorrectToolForDrops();
        for (int i = 0; i < 36 && !right; i++) right = mc.player.getInventory().getItem(i).isCorrectToolForDrops(s);
        return Math.max(4, (int) Math.ceil(hard * (right ? 30.0f : 100.0f) / speed)) + (falls ? 60 : 0);
    }
}
