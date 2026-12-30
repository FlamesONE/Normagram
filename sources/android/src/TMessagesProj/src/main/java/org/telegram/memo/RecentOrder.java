package org.telegram.memo;

import java.util.*;
import java.util.function.ToLongFunction;

public final class RecentOrder<T> {
    private final Map<Long,Integer> times = new HashMap<>();
    private final ToLongFunction<T> key;

    public RecentOrder(ToLongFunction<T> key) { this.key = key; }

    public void use(long id, int date) { times.put(id, date); }
    public int date(T value) { return times.getOrDefault(key.applyAsLong(value), 0); }

    public ArrayList<T> merge(List<T> local, List<T> incoming, List<Integer> dates, int limit) {
        LinkedHashMap<Long,T> values = new LinkedHashMap<>();
        for (T item : local) values.put(key.applyAsLong(item), item);
        for (int i = 0; i < incoming.size(); i++) {
            T item = incoming.get(i);
            long id = key.applyAsLong(item);
            int date = i < dates.size() ? dates.get(i) : 0;
            if (date >= times.getOrDefault(id, 0)) times.put(id, date);
            values.put(id, item);
        }
        ArrayList<T> result = new ArrayList<>(values.values());
        result.sort((a,b) -> Integer.compare(date(b), date(a)));
        if (limit > 0 && result.size() > limit) result.subList(limit, result.size()).clear();
        var stamps = new HashMap<>(times);
        times.clear();
        for (T item : result) {
            long id = key.applyAsLong(item);
            times.put(id, stamps.getOrDefault(id, 0));
        }
        return result;
    }
}
