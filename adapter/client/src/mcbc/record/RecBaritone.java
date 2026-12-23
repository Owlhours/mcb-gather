package mcbc.record;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;

/** Baritone's goal, whether it is pathing, and the process in control. Only loaded once Baritone is known present. */
final class RecBaritone {
    private RecBaritone() { }

    /** A mine goal is a composite of every target's stand cells and changes every few ticks: count + nearest 2 only. */
    static String summary(baritone.api.pathing.goals.Goal g) {
        if (g instanceof baritone.api.pathing.goals.GoalComposite c) {
            var gs = c.goals();
            StringBuilder sb = new StringBuilder("composite of ").append(gs.length).append(':');
            for (int i = 0; i < Math.min(2, gs.length); i++) sb.append(' ').append(gs[i]);
            return sb.append(gs.length > 2 ? " ..." : "").toString();
        }
        return g.toString();
    }

    static String[] poll() {
        IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
        var goal = b.getPathingBehavior().getGoal();
        String proc = b.getPathingControlManager().mostRecentInControl().map(p -> p.displayName()).orElse("none");
        return new String[] {goal == null ? "none" : summary(goal), b.getPathingBehavior().isPathing() ? "1" : "0", proc};
    }
}
