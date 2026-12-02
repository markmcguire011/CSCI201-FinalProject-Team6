package edu.usc.marketplace.app;

import edu.usc.marketplace.dao.Database;
import edu.usc.marketplace.live.BroadcastService;
import edu.usc.marketplace.live.LiveEvent;
import edu.usc.marketplace.service.Mailer;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.*;
import java.util.logging.*;

/**
 * Delivers the durable listing_events rows written inside each listing change's transaction (section 14):
 * listing.created / listing.updated / listing.status go to every open tab through BroadcastService, and the
 * buyer's review request is emailed. Because the rows are only visible after the commit, live events are never
 * sent for a change that was rolled back. A failed email is retried with a growing wait.
 */
final class ListingJobs implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(ListingJobs.class.getName());
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread t = new Thread(task, "listing-events");
        t.setDaemon(true);
        return t;
    });
    private final Database db;

    ListingJobs(Database db) {
        this.db = db;
        worker.scheduleWithFixedDelay(() -> run(this::deliverBatch), 0, 300, TimeUnit.MILLISECONDS);
    }

    private static void run(Runnable task) {
        try { task.run(); }
        catch (RuntimeException ex) { LOG.log(Level.WARNING, "Listing background task failed.", ex); }
    }

    private void deliverBatch() {
        for (int i = 0; i < 50 && !Thread.currentThread().isInterrupted(); i++) {
            boolean found = db.inTransaction(c -> {
                String sql = "SELECT e.*, u.email, l.title, l.price, l.status, l.seller_id, l.deleted_by_admin, "
                        + "s.full_name AS seller_name FROM listing_events e LEFT JOIN users u ON u.user_id=e.recipient_id "
                        + "JOIN listings l ON l.listing_id=e.listing_id JOIN users s ON s.user_id=l.seller_id "
                        + "WHERE e.delivered=FALSE AND e.next_attempt_at<=NOW() ORDER BY e.event_id LIMIT 1 FOR UPDATE OF e SKIP LOCKED";
                try (var select = c.prepareStatement(sql); var row = select.executeQuery()) {
                    if (!row.next()) return false;
                    long id = row.getLong("event_id");
                    int listing = row.getInt("listing_id");
                    boolean done;
                    if ("BuyerReviewRequested".equals(row.getString("event_type"))) {
                        done = Mailer.get().isConfigured() && Mailer.get().send(row.getString("email"),
                                "Review your USC Marketplace purchase", "Your purchase of listing #" + listing
                                + " is complete. Open USC Marketplace to review the seller.", "listing-event-" + id);
                    } else {
                        String type = switch (row.getString("event_type")) {
                            case "ListingCreated" -> "listing.created";
                            case "ListingUpdated" -> "listing.updated";
                            default -> "listing.status";
                        };
                        BroadcastService.broadcastAll(new LiveEvent(type, eventData(type, id, row)));
                        done = true;
                    }
                    try (var update = c.prepareStatement("UPDATE listing_events SET delivered=?, attempts=attempts+1, "
                            + "next_attempt_at=TIMESTAMPADD(MINUTE, LEAST(60, attempts+1), NOW()) WHERE event_id=?")) {
                        update.setBoolean(1, done);
                        update.setLong(2, id);
                        update.executeUpdate();
                    }
                }
                return true;
            });
            if (!found) return;
        }
    }

    /**
     * What the browser gets. Every event has eventId, id and version, so a page can ignore one older than what it shows.
     * listing.created adds what the "just listed" notice names; listing.status adds the new status, or REMOVED when
     * an administrator deleted the listing (nothing else about a removed listing is sent).
     */
    static Map<String, Object> eventData(String type, long eventId, ResultSet row) throws SQLException {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("eventId", eventId);
        data.put("id", row.getInt("listing_id"));
        data.put("version", row.getInt("version"));
        boolean removed = row.getBoolean("deleted_by_admin");
        if ("listing.status".equals(type)) data.put("status", removed ? "REMOVED" : row.getString("status"));
        if ("listing.created".equals(type) && !removed) {
            data.put("title", row.getString("title"));
            data.put("price", row.getInt("price"));
            data.put("sellerId", row.getInt("seller_id"));
            data.put("sellerFirstName", firstName(row.getString("seller_name")));
        }
        return data;
    }

    private static String firstName(String fullName) {
        String name = fullName == null ? "" : fullName.trim();
        int space = name.indexOf(' ');
        return space < 0 ? name : name.substring(0, space);
    }

    public void close() {
        worker.shutdownNow();
        try { worker.awaitTermination(15, TimeUnit.SECONDS); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
