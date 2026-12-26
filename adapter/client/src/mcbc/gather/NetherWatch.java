package mcbc.gather;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import mcb.gather.Cell;
import mcb.gather.NetherLimits;
import mcb.gather.PortalPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * What a {@link GatherRun} outside the shell in the Nether has to mind: {@link NetherLimits} asked with the game's world, and the guard that keeps
 * every hand off the shell, its frame, its tunnel and the cell in front of the plug. A run without one is an overworld run.
 */
final class NetherWatch {
    /** Of these one is enough: bastions and fortresses (and the odd ruined portal) are made of them, nothing else is. */
    static final Set<Block> FORT = Set.of(Blocks.NETHER_BRICKS, Blocks.CRACKED_NETHER_BRICKS, Blocks.CHISELED_NETHER_BRICKS, Blocks.NETHER_BRICK_FENCE, Blocks.NETHER_BRICK_STAIRS,
        Blocks.POLISHED_BLACKSTONE_BRICKS, Blocks.CRACKED_POLISHED_BLACKSTONE_BRICKS, Blocks.GILDED_BLACKSTONE);

    final NetherLimits limits;
    final BaseGuard guard;
    private final java.util.List<Item> items;
    private final Set<BlockPos> shell = new HashSet<>();
    private int t;
    private boolean fort;

    NetherWatch(PortalPlan plan, int column, int side, java.util.List<Item> items) {
        this.items = items;
        PortalPlan.Cell mid = plan.w(1, 1, 0), land = plan.landing(column, side);
        limits = new NetherLimits(mcbc.GameTime.CLOCK, new Cell(mid.x(), mid.y(), mid.z())).after(items.stream().map(GameFacts::id).toList());
        for (PortalPlan.Cell c : plan.frameBox()) shell.add(pos(c));
        List<PortalPlan.Stage> st = plan.shellStages(column, side, true);
        for (PortalPlan.Stage s : st.subList(1, st.size())) for (PortalPlan.Cell c : s.wants().keySet()) shell.add(pos(c));   // (the first is the walkway to build from: nothing to keep)
        for (int dy = -1; dy <= 1; dy++) shell.add(pos(land.add(0, dy, 0)));   // (it has to stand there to open the plug)
        guard = new BaseGuard(shell);
    }

    private static BlockPos pos(PortalPlan.Cell c) { return new BlockPos(c.x(), c.y(), c.z()); }

    /** Cells never mined: a few by name, the rest by a rule. Baritone asks from its own thread: the rule reads no world. */
    static final class LeaveOut extends HashSet<BlockPos> {
        private final transient Predicate<BlockPos> rule;

        LeaveOut(Set<BlockPos> cells, Predicate<BlockPos> rule) { super(cells); this.rule = rule; }

        @Override public boolean contains(Object o) { return super.contains(o) || o instanceof BlockPos p && rule.test(p); }
    }

    /** The shell, what the own walker put down, and what {@link NetherLimits#leaveOut} says. */
    Set<BlockPos> never() {
        return new LeaveOut(shell, p -> limits.leaveOut(p.getX(), p.getY(), p.getZ()) || OwnWalk.placedCells().contains(p));
    }

    /** Every tick outside: why it has to go home now, or null. */
    String home(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (t++ % 20 == 0) fort = fortNear(mc, p.blockPosition(), NetherLimits.FORT);
        int blocks = 0, uses = NetherRun.pickaxeUses(p), room = Chests.freeSlots(p) * 64;
        for (Item item : items) room += GatherRun.topUp(p, item);
        for (int i = 0; i < 36; i++) { ItemStack s = p.getInventory().getItem(i); if (!items.contains(s.getItem()) && NetherRun.blastProof(s)) blocks += s.getCount(); }
        return limits.home(p.getX(), p.getY(), p.getZ(), blocks, uses, room, fort);
    }

    static boolean fortNear(Minecraft mc, BlockPos at, int r) {
        for (BlockPos q : BlockPos.betweenClosed(at.offset(-r, -r, -r), at.offset(r, r, r))) if (FORT.contains(mc.level.getBlockState(q).getBlock())) return true;
        return false;
    }

    /** What is not put down on the way: the goal's own (less than there is of it), and the blast-proof ones (the tunnel, the frame). Netherrack and dirt do. */
    static Map<String, Integer> keep(Map<String, Integer> goal) {
        Map<String, Integer> m = new LinkedHashMap<>(goal);
        for (String k : mcb.gather.Scaffolding.KINDS) if (!k.equals("dirt") && !k.equals("coarse_dirt") && !k.equals("netherrack")) m.putIfAbsent(k, 10_000);
        return m;
    }

    /** The next place to look for blocks from, a cell to stand in; null after the last. */
    BlockPos nextSpot(Minecraft mc) {
        for (Cell c; (c = limits.nextSpot()) != null; ) {
            if (!mcbc.LocalClient.loaded(mc.level, c.x(), c.z())) continue;
            for (int i = 0; i <= 40; i++) {
                Cell q = new Cell(c.x(), c.y() + (i % 2 == 0 ? -i / 2 : (i + 1) / 2), c.z());
                if (!limits.leaveOut(q.x(), q.y(), q.z()) && mcb.gather.WalkBack.canStand(new mcbc.LevelGround(mc.level), q)) return new BlockPos(q.x(), q.y(), q.z());
            }
        }
        return null;
    }
}
