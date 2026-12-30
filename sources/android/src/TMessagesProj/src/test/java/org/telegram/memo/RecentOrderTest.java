package org.telegram.memo;

import java.util.List;
public final class RecentOrderTest {
    public static void main(String[] args) {
        RecentOrder<Integer> order = new RecentOrder<>(i -> i);
        var local = order.merge(List.of(), List.of(1,2,3), List.of(10,9,8), 0);
        var merged = order.merge(local, List.of(2,4,1), List.of(11,9,5), 0);
        if (!merged.equals(List.of(2,1,4,3))) throw new AssertionError(merged);
        if (!order.merge(merged,List.of(),List.of(),2).equals(List.of(2,1))) throw new AssertionError();
        System.out.println("RecentOrderTest OK");
    }
}
