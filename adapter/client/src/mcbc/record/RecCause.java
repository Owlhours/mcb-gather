package mcbc.record;

import net.minecraft.core.BlockPos;

/** Set by the game-mode mixin while the server handles the player's click (server thread only). */
public final class RecCause {
    private RecCause() { }

    public static void enter(int kind, BlockPos p) {
        Recorder.ctxKind = kind;
        Recorder.cx = p.getX(); Recorder.cy = p.getY(); Recorder.cz = p.getZ();
    }

    public static void exit() { Recorder.ctxKind = 0; }
}
