package edu.usc.marketplace.service;

import edu.usc.marketplace.dao.Database;
import edu.usc.marketplace.dao.NotificationDAO;
import edu.usc.marketplace.model.Listing;
import edu.usc.marketplace.model.ListingStatus;
import edu.usc.marketplace.model.NotificationType;
import edu.usc.marketplace.live.BroadcastService;
import edu.usc.marketplace.live.LiveEvent;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;

/**
 * Creates in-app notifications and pushes the new unread count to the bell.
 *
 * Notifications are written inside the transaction of the change they report, so they exist exactly when the
 * change does. Callers collect who was notified and call push() after the transaction commits.
 */
public class NotificationService {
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
     * After the transaction commits: sends notification.new with each user's new unread count to their open tabs
     * (section 14). The count is read on a BroadcastService worker thread, and only for users with a tab open.
     * Never throws, because the change it reports is already saved. A push lost to a restart is fine: every page
     * loads the count from /api/me.
     */
    public void push(Collection<Integer> users) {
        for (int user : Set.copyOf(users)) {
            BroadcastService.sendToUser(user,
                    () -> new LiveEvent("notification.new", Map.of("count", notifications.unreadCount(user))));
        }
    }
}
