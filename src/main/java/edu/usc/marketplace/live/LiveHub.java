package edu.usc.marketplace.live;

import jakarta.websocket.Session;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every open tab (section 14), plus each logged-in user's tabs.
 * Guests' tabs are only in the first set, so they get the public listing events and nothing addressed to a user.
 */
public final class LiveHub {
    private static final Set<Session> tabs = ConcurrentHashMap.newKeySet();
    private static final Map<Integer, Set<Session>> byUser = new ConcurrentHashMap<>();

    private LiveHub() {
    }

    /** userId is null for a guest. */
    public static void add(Integer userId, Session tab) {
        tabs.add(tab);
        if (userId == null) return;
        // Inside compute, so a remove() emptying the same set at the same moment cannot drop this tab.
        byUser.compute(userId, (id, set) -> {
            Set<Session> all = set == null ? ConcurrentHashMap.newKeySet() : set;
            all.add(tab);
            return all;
        });
    }

    public static void remove(Integer userId, Session tab) {
        tabs.remove(tab);
        if (userId == null) return;
        byUser.computeIfPresent(userId, (id, set) -> {
            set.remove(tab);
            return set.isEmpty() ? null : set;
        });
    }

    public static Set<Session> all() {
        return tabs;
    }

    public static Set<Session> tabsOf(int userId) {
        return byUser.getOrDefault(userId, Set.of());
    }

    public static boolean isConnected(int userId) {
        return byUser.containsKey(userId);
    }
}
