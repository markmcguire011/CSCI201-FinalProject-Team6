package edu.usc.marketplace.service;

import edu.usc.marketplace.dao.Database;
import edu.usc.marketplace.dao.NotificationDAO;
import edu.usc.marketplace.model.Listing;
import edu.usc.marketplace.model.ListingStatus;
import edu.usc.marketplace.model.NotificationType;
import edu.usc.marketplace.servlet.ListingEvents;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Creates in-app notifications and pushes the new unread count to the bell.
 *
 * Notifications are written inside the transaction of the change they report, so they exist exactly when the
 * change does. Callers collect who was notified and call push() after the transaction commits.
 */
public class NotificationService {
    private static final Logger LOG = Logger.getLogger(NotificationService.class.getName());

    // ponytail: in-memory queue, a push lost to a restart is fine because every page loads the count from /api/me.
    private static final ExecutorService PUSHER = Executors.newSingleThreadExecutor(task -> {
        Thread t = new Thread(task, "notification-push");
        t.setDaemon(true);
        return t;
    });

    private final NotificationDAO notifications;

    public NotificationService(Database db) {
        notifications = new NotificationDAO(db);
    }

    public NotificationService() {
        this(Database.get());
    }

    /** Opens the listing's pop-up on Browse. */
    public static String link(int listingId) {
        return "index.html?listing=" + listingId;
    }

    /**
     * Called inside the transaction that changed the listing, with the row before and after the change.
     * A lower price notifies everyone who saved it (PRICE_DROP), and so does becoming Sold (SOLD).
     * Returns who was notified, for push().
     */
    public List<Integer> onListingChanged(Connection c, Listing before, Listing after) throws SQLException {
        Set<Integer> notified = new LinkedHashSet<>();
        String title = "\"" + after.getTitle() + "\"";
        int id = after.getId();
        if (after.getPrice() < before.getPrice()) {
            notified.addAll(notifications.notifySavers(c, id, NotificationType.PRICE_DROP,
                    "Price drop: " + title + " is now $" + after.getPrice() + " (was $" + before.getPrice() + ").", link(id)));
        }
        if (after.getStatus() == ListingStatus.SOLD && before.getStatus() != ListingStatus.SOLD) {
            notified.addAll(notifications.notifySavers(c, id, NotificationType.SOLD,
                    title + ", which you saved, was marked Sold.", link(id)));
        }
        return List.copyOf(notified);
    }

    /** One notification for one user, inside the caller's transaction. Pass the user to push() after it commits. */
    public void notifyUser(Connection c, int userId, NotificationType type, Integer listingId, String text, String link)
            throws SQLException {
        notifications.notifyUser(c, userId, type, listingId, text, link);
    }

    /**
     * After the transaction commits: a background thread sends each user's new unread count to their open pages.
     * Never throws, because the change it reports is already saved.
     */
    public void push(Collection<Integer> users) {
        for (int user : Set.copyOf(users)) {
            if (!ListingEvents.isConnected(user)) continue;   // no open page; the next page load reads the count
            try {
                PUSHER.execute(() -> {
                    try {
                        ListingEvents.sendUnread(user, notifications.unreadCount(user));
                    } catch (RuntimeException e) {
                        LOG.log(Level.WARNING, "Could not push the unread count to user " + user, e);
                    }
                });
            } catch (RejectedExecutionException e) {
                return;   // the application is stopping
            }
        }
    }

    /** Called when Tomcat stops the application. */
    public static void shutdown() {
        PUSHER.shutdownNow();
    }
}
