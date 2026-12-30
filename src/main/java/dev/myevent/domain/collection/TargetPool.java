package dev.myevent.domain.collection;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/** Ordered, distinct target IDs. IDs must have stable equality and hash codes. */
public final class TargetPool<T> {
    private final List<T> ids;

    private TargetPool(List<T> ids) {
        this.ids = List.copyOf(ids);
    }

    public static <T> TargetPool<T> of(List<T> ids) {
        return collect(ids, Function.identity(), ignored -> true);
    }

    /** The first occurrence defines each ID; later duplicates cannot bypass the filter. */
    public static <S, T> TargetPool<T> collect(List<S> source, Function<? super S, ? extends T> id,
                                               Predicate<? super S> eligible) {
        Objects.requireNonNull(id);
        Objects.requireNonNull(eligible);
        var seen = new HashSet<T>();
        var result = new ArrayList<T>();
        for (S item : source) {
            T key = Objects.requireNonNull(id.apply(Objects.requireNonNull(item)));
            if (seen.add(key) && eligible.test(item)) result.add(key);
        }
        return new TargetPool<>(result);
    }

    public List<T> ids() {
        return ids;
    }

    /** Uniform subset, without replacement. Changing the order is a separate operation. */
    public TargetPool<T> select(int count, RandomGenerator random) {
        Objects.requireNonNull(random);
        if (count < 1 || count > ids.size()) throw new IllegalArgumentException("Invalid sample size");
        if (count == ids.size()) return this;
        var selected = new ArrayList<T>(count);
        int remaining = ids.size();
        for (T id : ids) {
            int needed = count - selected.size();
            if (needed == 0) break;
            // Each remaining item has inclusion probability needed / remaining.
            if (needed == remaining || random.nextInt(remaining) < needed) selected.add(id);
            remaining--;
        }
        return new TargetPool<>(selected);
    }

    public TargetPool<T> shuffle(RandomGenerator random) {
        var shuffled = new ArrayList<>(ids);
        Collections.shuffle(shuffled, Objects.requireNonNull(random));
        return new TargetPool<>(shuffled);
    }
}
