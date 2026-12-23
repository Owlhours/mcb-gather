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
        @Override public boolean guarded(int x, int y, int z) { BaseGuard g = BaseGuard.active(); return g != null && (g.everywhere || g.inBase(x, y, z)); }   // (as BaseGuard.allowsBreak: the guard's height range)
        @Override public boolean inBuild(int x, int y, int z) { return false; }   // (the walker never digs in the box: its legs end beside it)
    }, null);

    /** May the block at (x,y,z) be broken by the walker? The rule, plus: not liquid, breakable. */
    static boolean mayBreak(int x, int y, int z) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return false;
        BlockPos p = new BlockPos(x, y, z);
        BlockState s = mc.level.getBlockState(p);
        if (!s.getFluidState().isEmpty() || s.getDestroySpeed(mc.level, p) < 0) return false;
        return RULE.mayBreak(x, y, z);
    }

    private static int logged;
    private static int refuse(String why, int x, int y, int z) {
        if ((Boolean.getBoolean("mcbc.verbose") || "verbose".equalsIgnoreCase(System.getProperty("mcbc.ownWalk", ""))) && logged++ < 40) mcbc.McbcMod.LOG.info("[ownwalk] may not dig {},{},{}: {}", x, y, z, why);
        return -1;
    }

    static int mineTicks(int x, int y, int z) {
        if (!mayBreak(x, y, z)) {
            BaseGuard g = BaseGuard.active();
            return refuse(String.valueOf(RULE.why(x, y, z)), x, y, z);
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
