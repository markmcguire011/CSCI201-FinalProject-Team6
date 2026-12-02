package section14;

import edu.usc.marketplace.dao.ListingActions;
import edu.usc.marketplace.live.BroadcastService;
import edu.usc.marketplace.live.ExpiryJob;
import edu.usc.marketplace.live.LiveEvent;
import edu.usc.marketplace.live.LiveHub;
import edu.usc.marketplace.servlet.BaseServlet;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Section 14 without a server: who gets which live event, closed tabs, logged-out tabs, and the daily job. */
class LiveUpdatesTest {
    private final List<Session> opened = new ArrayList<>();

    /** A browser tab: records what it was sent. userId null is a guest; loggedIn false is a tab left open after Log Out. */
    private final class Tab {
        final List<String> received = Collections.synchronizedList(new ArrayList<>());
        final AtomicBoolean open = new AtomicBoolean(true);
        final Map<String, Object> props = new HashMap<>();
        final Session session;
        Integer loggedInAs;

        Tab(Integer userId) {
            loggedInAs = userId;
            RemoteEndpoint.Basic remote = (RemoteEndpoint.Basic) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {RemoteEndpoint.Basic.class}, (p, m, a) -> {
                        if (m.getName().equals("sendText")) received.add((String) a[0]);
                        return null;
                    });
            session = (Session) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Session.class},
                    (p, m, a) -> switch (m.getName()) {
                        case "isOpen" -> open.get();
                        case "getBasicRemote" -> remote;
                        case "getUserProperties" -> props;
                        case "close" -> { open.set(false); yield null; }
                        case "hashCode" -> System.identityHashCode(p);
                        case "equals" -> p == a[0];
                        default -> null;
                    });
            if (userId != null) {
                props.put("userId", userId);
                props.put("httpSession", Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {HttpSession.class},
                        (p, m, a) -> m.getName().equals("getAttribute") && BaseServlet.SESSION_USER_ID.equals(a[0]) ? loggedInAs : null));
            }
            LiveHub.add(userId, session);
            opened.add(session);
        }
    }

    @AfterEach
    void closeTabs() {
        for (Session s : opened) LiveHub.remove((Integer) s.getUserProperties().get("userId"), s);
    }

    /** The sends happen on worker threads: wait until the condition holds (or fail after 2 seconds). */
    private static void eventually(java.util.function.BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 200 && !condition.getAsBoolean(); i++) Thread.sleep(10);
        assertTrue(condition.getAsBoolean());
    }

    @Test void listingEventsReachEveryOpenTabIncludingGuests() throws Exception {
        Tab guest = new Tab(null), member = new Tab(7);
        BroadcastService.broadcastAll(new LiveEvent("listing.status", Map.of("id", 42, "status", "SOLD")));
        eventually(() -> guest.received.size() == 1 && member.received.size() == 1);
        assertTrue(guest.received.get(0).startsWith("{\"type\":\"listing.status\",\"data\":{"));
        assertTrue(guest.received.get(0).contains("\"status\":\"SOLD\""));
    }

    @Test void userEventsReachOnlyThatUsersTabs() throws Exception {
        Tab guest = new Tab(null), mine1 = new Tab(7), mine2 = new Tab(7), theirs = new Tab(8);
        BroadcastService.sendToUser(7, new LiveEvent("notification.new", Map.of("count", 3)));
        eventually(() -> mine1.received.size() == 1 && mine2.received.size() == 1);
        Thread.sleep(50);
        assertTrue(guest.received.isEmpty());
        assertTrue(theirs.received.isEmpty());
    }

    @Test void aTabLeftOpenAfterLogOutGetsNothingAndIsClosed() throws Exception {
        Tab stale = new Tab(7), current = new Tab(7);
        stale.loggedInAs = null;   // logged out in this tab's session
        BroadcastService.sendToUser(7, new LiveEvent("message.new", Map.of("x", 1)));
        eventually(() -> current.received.size() == 1);
        eventually(() -> !stale.open.get());
        assertTrue(stale.received.isEmpty());
        assertFalse(LiveHub.tabsOf(7).contains(stale.session));
    }

    @Test void closedTabsAreRemovedAndNothingIsBuiltForAUserWithNoTab() throws Exception {
        Tab closed = new Tab(9);
        closed.open.set(false);
        BroadcastService.broadcastAll(new LiveEvent("listing.created", Map.of("id", 1)));
        eventually(() -> !LiveHub.all().contains(closed.session));
        assertTrue(closed.received.isEmpty());

        AtomicInteger built = new AtomicInteger();
        BroadcastService.sendToUser(12345, () -> { built.incrementAndGet(); return new LiveEvent("notification.new", Map.of()); });
        Thread.sleep(50);
        assertEquals(0, built.get());   // no database read for someone with no page open
    }

    @Test void theDailyJobCatchesFailuresSoItRunsAgainTomorrow() {
        AtomicInteger runs = new AtomicInteger();
        ExpiryJob job = new ExpiryJob(() -> {
            runs.incrementAndGet();
            throw new IllegalStateException("database down");
        });
        assertDoesNotThrow(job::run);
        assertDoesNotThrow(job::run);
        assertEquals(2, runs.get());
    }

    @Test void theDailyJobRunsTheExpiry() {
        AtomicInteger expired = new AtomicInteger();
        new ExpiryJob(() -> new ListingActions(null, null) {
            @Override public void expireInactiveListings() { expired.incrementAndGet(); }
        }).run();
        assertEquals(1, expired.get());
    }
}
