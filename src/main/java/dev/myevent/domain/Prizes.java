package dev.myevent.domain;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Tier zero pays every non-host finisher. Positive tiers index the eligible payout order. */
public record Prizes(List<Item> items) {
    public static final Prizes NONE = new Prizes(List.of());

    public record Item(int tier, String material, int amount) {
        public Item {
            if (tier < 0 || tier > 32 || !material.matches("[A-Z0-9_]{1,80}") || amount < 1 || amount > 64) {
                throw new IllegalArgumentException("Invalid prize");
            }
        }
    }

    public Prizes {
        items = List.copyOf(items);
        if (items.size() > 33) throw new IllegalArgumentException();
        int expected = 1;
        for (int i = 0; i < items.size(); i++) {
            int tier = items.get(i).tier();
            if (tier == 0 && i == 0) continue;
            if (tier != expected++) throw new IllegalArgumentException("Invalid prize order");
        }
    }

    public Map<String, Long> required(int capacity) {
        if (capacity < 1) throw new IllegalArgumentException();
        var costs = new HashMap<String, Long>();
        for (var item : items) {
            if (item.tier() > capacity) throw new IllegalArgumentException("More places than participants");
            long amount = item.tier() == 0 ? (long) capacity * item.amount() : item.amount();
            costs.merge(item.material(), amount, Math::addExact);
        }
        return Map.copyOf(costs);
    }
}
