package mcbc.gather;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.IBaritoneProvider;
import baritone.api.behavior.IPathingBehavior;
import baritone.api.event.events.PathEvent;
import baritone.api.event.listener.IEventBus;
import baritone.api.event.listener.IGameEventListener;
import baritone.api.pathing.goals.Goal;
import baritone.api.process.ICustomGoalProcess;
import baritone.api.process.IMineProcess;
import baritone.api.utils.IInputOverrideHandler;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import mcbc.TestClient;

/**
 * Baritone as the gathering code sees it (real settings, the orders given noted, nothing walks): the walk stays under way
 * until cancelled, or until the test says Baritone stopped by itself ({@link #goal} = null: arrived, or no path).
 */
final class FakeBaritone {
    Goal goal;
    boolean mining;
    int walks, cancels;
    /** Who listens to Baritone's events: kept from one test to the next, as in the game. */
    static final List<IGameEventListener> LISTENERS = new java.util.ArrayList<>();

    static void event(PathEvent e) { for (IGameEventListener l : LISTENERS) l.onPathEvent(e); }

    /** The one the gathering code talks to now. (The provider is a final field: it is swapped once, before any code gets compiled with it.) */
    private static FakeBaritone now;

    static FakeBaritone install() {
        if (now == null) provide();
        return now = new FakeBaritone();
    }

    private static void provide() {
        var walk = proxy(ICustomGoalProcess.class, (o, m, a) -> switch (m.getName()) {
            case "setGoalAndPath" -> { now.goal = (Goal) a[0]; now.walks++; yield null; }
            case "isActive" -> now.goal != null;
            default -> throw new UnsupportedOperationException(m.toString());
        });
        var mine = proxy(IMineProcess.class, (o, m, a) -> switch (m.getName()) {
            case "mine" -> { now.mining = true; yield null; }
            case "isActive" -> now.mining;
            default -> throw new UnsupportedOperationException(m.toString());
        });
        var path = proxy(IPathingBehavior.class, (o, m, a) -> switch (m.getName()) {
            case "cancelEverything" -> { now.goal = null; now.mining = false; now.cancels++; yield true; }
            case "isPathing" -> now.goal != null || now.mining;
            default -> throw new UnsupportedOperationException(m.toString());
        });
        var keys = proxy(IInputOverrideHandler.class, (o, m, a) -> null);
        var bus = proxy(IEventBus.class, (o, m, a) -> switch (m.getName()) {
            case "registerEventListener" -> { LISTENERS.add((IGameEventListener) a[0]); yield null; }
            default -> throw new UnsupportedOperationException(m.toString());
        });
        var b = proxy(IBaritone.class, (o, m, a) -> switch (m.getName()) {
            case "getCustomGoalProcess" -> walk;
            case "getMineProcess" -> mine;
            case "getPathingBehavior" -> path;
            case "getInputOverrideHandler" -> keys;
            case "getGameEventHandler" -> bus;
            default -> throw new UnsupportedOperationException(m.toString());
        });
        BaritoneAPI.getSettings();   // (its own set-up first)
        TestClient.set(BaritoneAPI.class, null, "provider", proxy(IBaritoneProvider.class, (o, m, a) -> switch (m.getName()) {
            case "getPrimaryBaritone" -> b;
            case "getAllBaritones" -> List.of(b);
            default -> throw new UnsupportedOperationException(m.toString());
        }));
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> c, InvocationHandler h) {
        return (T) Proxy.newProxyInstance(c.getClassLoader(), new Class<?>[] {c}, h);
    }
}
