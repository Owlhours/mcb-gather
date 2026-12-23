package mcbc.gather;

import mcb.schem.Schem;
import net.minecraft.core.BlockPos;

/** Starts a real survey run (no containers in sight), for the tests that need one going. */
final class GatherRunSurvey {
    static String start(Client c) {
        return GatherRun.survey(c.mc, "test", new Schem(1, 1, 1, new char[1]), new BlockPos(1, 64, 1), 32, st -> { });
    }

    static Storage with(Client c, Storage.Box... boxes) {
        String no = start(c);
        if (no != null) throw new AssertionError(no);
        Storage st = Storage.last;
        for (Storage.Box b : boxes) st.boxes.add(b);
        return st;
    }
}
