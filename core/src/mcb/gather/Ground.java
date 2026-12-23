package mcb.gather;

/**
 * What gathering's site choices ({@link BoxSite}, {@link WalkBack}) ask of the world. The client answers from its
 * level; the tests from a made-up grid.
 */
public interface Ground {
    /** The cell's chunk is loaded. */
    boolean loaded(int x, int y, int z);
    boolean air(int x, int y, int z);
    /** A full top face one can stand on. */
    boolean fullTop(int x, int y, int z);
    boolean mud(int x, int y, int z);
    /** Hurts whoever stands on it. */
    default boolean magma(int x, int y, int z) { return false; }
    boolean leavesOrLog(int x, int y, int z);
    /** A block placed there takes its place (air, plants, snow layers, fluids). */
    boolean replaceable(int x, int y, int z);
    boolean snowLayer(int x, int y, int z);
    /** Any fluid. */
    boolean fluid(int x, int y, int z);
    boolean water(int x, int y, int z);
    /** A non-empty collision box. */
    boolean collides(int x, int y, int z);
}
