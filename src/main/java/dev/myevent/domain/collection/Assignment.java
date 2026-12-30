package dev.myevent.domain.collection;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/** The complete ordered IDs can be stored and restored without replaying randomness. */
public final class Assignment<T> {
    private final Layout layout;
    private final List<T> ids;
    private final Map<T, Integer> positions;

    public Assignment(Layout layout, List<T> ids) {
        if (ids.size() != layout.size()) throw new IllegalArgumentException("Expected one ID per position");
        this.layout = layout;
        this.ids = List.copyOf(ids);
        var index = new HashMap<T, Integer>();
        for (int i = 0; i < this.ids.size(); i++) {
            if (index.put(this.ids.get(i), i + 1) != null) {
                throw new IllegalArgumentException("Duplicate target ID");
            }
        }
        this.positions = Map.copyOf(index);
    }

    public Layout layout() {
        return layout;
    }

    public List<T> ids() {
        return ids;
    }

    public T targetAt(int position) {
        return ids.get(position - 1);
    }

    public OptionalInt positionOf(T id) {
        Integer position = positions.get(id);
        return position == null ? OptionalInt.empty() : OptionalInt.of(position);
    }
}
