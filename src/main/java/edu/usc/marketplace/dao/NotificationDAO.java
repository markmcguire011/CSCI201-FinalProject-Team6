package edu.usc.marketplace.dao;

import edu.usc.marketplace.model.Notification;
import edu.usc.marketplace.model.NotificationType;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Reads and writes the notifications table. Writes run inside the transaction of the change they report. */
public class NotificationDAO extends BaseDAO<Notification> {
    public static final int RECENT = 20;

    private static final String INSERT =
            "INSERT INTO notifications (user_id, type, listing_id, text, link) VALUES (?, ?, ?, ?, ?)";

    public NotificationDAO(Database db) {
        super(db);
    }

    public NotificationDAO() {
        super();
    }

    @Override
    protected Notification mapRow(ResultSet rs) throws SQLException {
        Notification n = new Notification();
        n.setId(rs.getInt("notification_id"));
        n.setUserId(rs.getInt("user_id"));
        n.setType(rs.getString("type"));
        n.setListingId(intOrNull(rs, "listing_id"));
        n.setText(rs.getString("text"));
        n.setLink(rs.getString("link"));
        n.setRead(rs.getBoolean("is_read"));
        n.setCreatedAt(time(rs, "created_at"));
        return n;
    }

    public void notifyUser(Connection c, int userId, NotificationType type, Integer listingId, String text, String link)
            throws SQLException {
        insert(c, INSERT, userId, type, listingId, text, link);
    }

    /**
     * One notification for every user who saved the listing. Returns who was notified.
     * The caller holds the listing's row lock, and saving takes the same lock, so nobody saves it in between.
     */
    public List<Integer> notifySavers(Connection c, int listingId, NotificationType type, String text, String link)
            throws SQLException {
        List<Integer> savers = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT user_id FROM saved_listings WHERE listing_id = ?")) {
            bind(ps, listingId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) savers.add(rs.getInt(1));
            }
        }
        for (int user : savers) notifyUser(c, user, type, listingId, text, link);
        return savers;
    }

    /** The newest 20, for the bell. */
    public List<Notification> recent(int userId) {
        return queryList("SELECT * FROM notifications WHERE user_id = ? ORDER BY created_at DESC, notification_id DESC LIMIT "
                + RECENT, userId);
    }

    public int unreadCount(int userId) {
        return (int) queryLong("SELECT COUNT(*) FROM notifications WHERE user_id = ? AND is_read = FALSE", userId);
    }

    /** Opening the bell marks everything read. */
    public void markRead(int userId) {
        update("UPDATE notifications SET is_read = TRUE WHERE user_id = ? AND is_read = FALSE", userId);
    }
}
