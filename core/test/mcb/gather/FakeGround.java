package mcb.gather;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * A made-up world for {@link Ground}: stone up to y 63, air above, and whatever {@link #set} puts in. The answers for
 * each kind follow the game's blocks: mud and magma have a full top for support and a collision box; a log too, and it answers
 * {@link #leavesOrLog}; a plant and one snow layer are replaceable and can be walked through; water and lava are replaceable and
 * fluids. A column can be {@link #unload}ed: only {@link #loaded} tells, the blocks read as before, so that a choice
 * that does not ask would take it.
 */
class FakeGround implements Ground {
    enum Kind { AIR, STONE, MUD, MAGMA, LOG, WATER, LAVA, PLANT, SNOW }

    private final Map<Cell, Kind> set = new HashMap<>();
    private final Set<Cell> unloaded = new HashSet<>();   // columns, at y 0

    FakeGround set(int x, int y, int z, Kind k) { set.put(new Cell(x, y, z), k); return this; }

    FakeGround unload(int x, int z) { unloaded.add(new Cell(x, 0, z)); return this; }

    Kind at(int x, int y, int z) {
        Kind k = set.get(new Cell(x, y, z));
        return k != null ? k : base(x, y, z);
    }

    Kind base(int x, int y, int z) { return y <= 63 ? Kind.STONE : Kind.AIR; }

    @Override public boolean loaded(int x, int y, int z) { return !unloaded.contains(new Cell(x, 0, z)); }
    @Override public boolean air(int x, int y, int z) { return at(x, y, z) == Kind.AIR; }
    @Override public boolean fullTop(int x, int y, int z) { Kind k = at(x, y, z); return k == Kind.STONE || k == Kind.MUD || k == Kind.MAGMA || k == Kind.LOG; }
    @Override public boolean mud(int x, int y, int z) { return at(x, y, z) == Kind.MUD; }
    @Override public boolean magma(int x, int y, int z) { return at(x, y, z) == Kind.MAGMA; }
    @Override public boolean leavesOrLog(int x, int y, int z) { return at(x, y, z) == Kind.LOG; }
    @Override public boolean replaceable(int x, int y, int z) { Kind k = at(x, y, z); return k != Kind.STONE && k != Kind.MUD && k != Kind.MAGMA && k != Kind.LOG; }
    @Override public boolean snowLayer(int x, int y, int z) { return at(x, y, z) == Kind.SNOW; }
    @Override public boolean fluid(int x, int y, int z) { Kind k = at(x, y, z); return k == Kind.WATER || k == Kind.LAVA; }
    @Override public boolean water(int x, int y, int z) { return at(x, y, z) == Kind.WATER; }
    @Override public boolean collides(int x, int y, int z) { return !replaceable(x, y, z); }
}
