package mcb.gather;

/**
 * "gathering bot should deal with hostile mobs. only hide when current equipment is not sufficient to deal with hordes of mobs."
 * What the player wears and holds now, as numbers instead of names of materials: how many heavy blows it still stands, how hard it
 * strikes, whether it heals. Asked again and again, so a broken sword, a new one or lost health changes the answer at once.
 */
public final class HordeGear {
    private HordeGear() { }

    /** A heavy blow on hard: a skeleton's arrow, 4.5 to 7.5 without armour (measured); a zombie's is 4.5. */
    public static final double BLOW = 6;
    /** From so many blows on, at the health it has now, and with a weapon of this damage, gear is sufficient for a horde. Set by the horde
     *  scenes, see {@link #sufficient}. */
    public static final double BLOWS = 6;
    public static final double WEAPON = 6;

    /** What is left of a blow after armour points, toughness (the game's CombatRules) and the sum of Protection levels worn (4 % each, 80 % at most). */
    public static double after(double blow, double armour, double toughness, int protection) {
        double a = Math.max(armour * 0.2, Math.min(20, armour - blow / (2 + toughness / 4)));
        return blow * (1 - Math.min(20, a) / 25) * (1 - Math.min(20, protection) / 25.0);
    }

    /** How many heavy blows a player with this health and armour stands. */
    public static double blows(double health, double armour, double toughness, int protection) { return health / after(BLOW, armour, toughness, protection); }

    /**
     * Sufficient to fight on: it stands {@link #BLOWS} heavy blows as it is now, its best weapon does {@link #WEAPON} a strike, and it can heal
     * (food 18 or more, or something to eat).
     */
    public static boolean sufficient(double health, double armour, double toughness, int protection, double weapon, boolean heals) {
        return heals && weapon >= WEAPON && blows(health, armour, toughness, protection) >= BLOWS;
    }
}
