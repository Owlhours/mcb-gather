package mcbc.gather;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * Where gathering walks: the builder's own route search ({@link OwnWalk}, with -Dmcbc.ownWalk=on) or, by default, Baritone
 * ({@link GatherBaritone}). Only the walking calls go through here; mining, breaking and the settings stay Baritone's.
 */
final class GatherWalk {
    private GatherWalk() { }

    static void getTo(BlockPos p) { if (OwnWalk.ON) OwnWalk.getTo(p); else GatherBaritone.getTo(p); }
    static void walkNear(BlockPos p, int range) { if (OwnWalk.ON) OwnWalk.walkNear(p, range); else GatherBaritone.walkNear(p, range); }
    static void walkInReach(BlockPos p) { if (OwnWalk.ON) OwnWalk.walkInReach(p); else GatherBaritone.walkNear(p, 2); }
    /** Into that very cell (a dropped item to pick up). The own walker's range 0 is "within 2.5 of it", which picks nothing up. */
    static void walkTo(BlockPos p) { if (OwnWalk.ON) OwnWalk.walkTo(p); else GatherBaritone.walkNear(p, 0); }
    static void walkXZ(int x, int z) { if (OwnWalk.ON) OwnWalk.walkXZ(x, z); else GatherBaritone.walkXZ(x, z); }
    static boolean walking() { return OwnWalk.ON ? OwnWalk.walking() : GatherBaritone.walking(); }
    static boolean pathing() { return OwnWalk.ON ? OwnWalk.pathing() || GatherBaritone.pathing() : GatherBaritone.pathing(); }
    /** Cancels both (cancel is also how a mining step ends). */
    static void cancel() { OwnMine.cancel(); if (OwnWalk.ON) OwnWalk.cancel(); GatherBaritone.cancel(); }
    /** Away from a hazard (lava, fire) at p, about dist blocks. */
    static void runAwayFrom(BlockPos p, int dist) {
        if (!OwnWalk.ON) { GatherBaritone.runAwayFrom(p, dist); return; }
        if (OwnWalk.runAway(Minecraft.getInstance(), p, dist)) return;
        var pl = Minecraft.getInstance().player;
        double dx = pl.getX() - (p.getX() + 0.5), dz = pl.getZ() - (p.getZ() + 0.5), len = Math.hypot(dx, dz);
        if (len < 0.5) { dx = 1; dz = 0; len = 1; }   // (above or below: any way, but the whole distance)
        OwnWalk.walkXZ((int) Math.round(pl.getX() + dx / len * dist), (int) Math.round(pl.getZ() + dz / len * dist));
    }
    static void tick(Minecraft mc) { OwnMine.tick(mc); OwnWalk.tick(mc); }
}
