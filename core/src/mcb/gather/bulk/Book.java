package mcb.gather.bulk;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What one run has read from the {@link Ledger} or written to it, so that it writes only the rows it has changed itself
 * since. A run holds a copy of every row of its build; a partner sharing the file may have newer ones, and those stay as
 * they are. A row the run loaded keeps its owner when the run does write it.
 */
public final class Book {
    private final Map<String, Ledger.Cache> held = new HashMap<>();

    /** A row as the run holds it right after loading it: not written until the run's own copy differs. */
    public void loaded(Ledger.Cache c) { held.put(c.id(), c); }

    /**
     * The run's containers as it has them now, and those it found gone: writes the rows that differ from what it held
     * (under the player they had) and takes off the gone ones it held. Nothing changed: the file is not touched.
     */
    public void write(Ledger ledger, List<Ledger.Cache> now, Collection<String> gone) {
        List<Ledger.Cache> changed = new ArrayList<>();
        for (Ledger.Cache c : now) {
            Ledger.Cache old = held.get(c.id());
            if (old != null && old.role().equals(c.role()) && old.items().equals(c.items())) continue;
            changed.add(old == null ? c : new Ledger.Cache(c.id(), old.owner(), c.build(), c.role(), c.dim(), c.x(), c.y(), c.z(), c.items(), c.updated()));
        }
        List<String> off = gone.stream().filter(held::containsKey).toList();
        if (changed.isEmpty() && off.isEmpty()) return;
        ledger.update(all -> {
            all.removeIf(c -> off.contains(c.id()) || changed.stream().anyMatch(o -> o.id().equals(c.id())));
            all.addAll(changed);
        });
        // (only now: a write that failed is tried again)
        for (Ledger.Cache c : changed) held.put(c.id(), c);
        off.forEach(held::remove);
    }

    /** A container that is no storage any more (a shulker box taken back): off the ledger. */
    public void remove(Ledger ledger, String id) {
        ledger.remove(id);
        held.remove(id);
    }
}
