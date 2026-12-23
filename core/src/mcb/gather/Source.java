package mcb.gather;

import java.util.List;

/**
 * Where a raw item comes from in the world: the natural blocks that drop it when broken, and what must be held to get
 * the drop (any one of {@code tools}; empty = a bare hand does). The tools come from the game (which items it calls
 * the right tool for the block); the list of natural blocks is {@link Sources#NATURAL}.
 *
 * @param item   the item dropped
 * @param blocks the blocks to break for it
 * @param tools  any one of these must be held for the drop; empty when the hand will do
 * @param cost   rough effort for one item, in the planner's units (one craft = 1); see {@link Sources}
 */
public record Source(String item, List<String> blocks, List<String> tools, double cost) {
    public Source {
        blocks = List.copyOf(blocks);
        tools = List.copyOf(tools);
    }
}
