package edu.usc.marketplace.live;

import edu.usc.marketplace.servlet.BaseServlet;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.Session;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Sends live events to open tabs on a pool of worker threads (section 14, Worker threads).
 *
 * A servlet never writes to a browser itself: it hands the event over here and returns right away, so one slow
 * connection never holds up the user who made the change. Two threads cannot write to the same WebSocket at
 * once, so each send is synchronized on its tab. A tab that is closed or fails is removed.
 *
 * Every method is safe to call after the commit of the change it reports, and never throws: the change is saved,
 * and a page that missed an event catches up when it reconnects.
 */
public final class BroadcastService {
    private static final Logger LOG = Logger.getLogger(BroadcastService.class.getName());
    public static final int WORKERS = 4;

    private static volatile ExecutorService pool;

    private BroadcastService() {
    }

    /** Called by AppLifecycleListener when the application starts. Also started on first use (tests). */
    public static synchronized void start() {
        if (pool != null && !pool.isShutdown()) return;
        AtomicInteger n = new AtomicInteger();
        pool = Executors.newFixedThreadPool(WORKERS, task -> {
            Thread t = new Thread(task, "live-broadcast-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /** Called by AppLifecycleListener when the application stops. */
    public static synchronized void shutdown() {
        if (pool != null) pool.shutdownNow();
    }

    /** To every open tab, guests included (listing changes, ratings). */
    public static void broadcastAll(LiveEvent event) {
        submit(() -> {
            String json = event.toJson();
            for (Session tab : LiveHub.all()) send(tab, json);
        });
    }

    /** To one user's open tabs only. */
    public static void sendToUser(int userId, LiveEvent event) {
        sendToUser(userId, () -> event);
    }

    /**
     * To one user's open tabs, with the event built on the worker thread (for example when it needs that user's
     * unread count from the database). Nothing is built when the user has no open tab.
     */
    public static void sendToUser(int userId, Supplier<LiveEvent> event) {
        if (!LiveHub.isConnected(userId)) return;
        submit(() -> {
            Set<Session> tabs = LiveHub.tabsOf(userId);
            if (tabs.isEmpty()) return;
            String json = event.get().toJson();
            for (Session tab : tabs) {
                // A tab left open after Log Out (or a session timeout) gets nothing more, and reconnects as a guest.
                if (!Integer.valueOf(userId).equals(loggedInUser(tab))) {
                    closeQuietly(tab);
                    continue;
                }
                send(tab, json);
            }
        });
    }

    private static void submit(Runnable work) {
        if (pool == null) start();
        try {
            pool.execute(() -> {
                try {
                    work.run();
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Could not send a live event", e);
                }
            });
        } catch (RejectedExecutionException e) {
            // the application is stopping
        }
    }

    private static void send(Session tab, String json) {
        if (!tab.isOpen()) {
            LiveHub.remove(userOf(tab), tab);
            return;
        }
        try {
            synchronized (tab) {
                tab.getBasicRemote().sendText(json);
            }
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.FINE, "A live tab went away while sending", e);
            closeQuietly(tab);
        }
    }

    /** The user the tab's login session still belongs to, or null if it has logged out or timed out. */
    private static Integer loggedInUser(Session tab) {
        if (!(tab.getUserProperties().get(SessionConfigurator.HTTP_SESSION) instanceof HttpSession http)) return null;
        try {
            return http.getAttribute(BaseServlet.SESSION_USER_ID) instanceof Integer id ? id : null;
        } catch (IllegalStateException ended) {
            return null;
        }
    }

    static Integer userOf(Session tab) {
        return tab.getUserProperties().get(SessionConfigurator.USER_ID) instanceof Integer id ? id : null;
    }

    private static void closeQuietly(Session tab) {
        LiveHub.remove(userOf(tab), tab);
        try {
            tab.close();
        } catch (IOException | RuntimeException ignored) {
            // already gone
        }
    }
}
