package mcb.gather.bulk;

/**
 * {@link Ownership} from the container itself: the same kind of block, not joined to another chest, and holding exactly
 * what the bot left in it and nothing else. An empty one says nothing about whose it is, so it counts only while the
 * run has had it all along.
 */
public final class Proof implements Ownership {
    @Override public String doubt(Container c) {
        if (!c.kind().equals(c.kindNow())) return c.kindNow() == null ? "there is no container now" : "it is a " + c.kindNow() + " now, not the " + c.kind() + " it was";
        if (c.joined()) return "it is joined to another chest";
        if (c.foreign() > 0) return "it holds things the bot does not put into one";
        if (!c.left().equals(c.found())) return "what is in it is not what the bot left there";
        if (c.left().isEmpty() && !c.watched()) return "it is empty, so nothing tells whose it is";
        return null;
    }
}
