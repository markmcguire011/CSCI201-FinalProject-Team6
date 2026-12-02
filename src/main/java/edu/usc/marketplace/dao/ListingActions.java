package edu.usc.marketplace.dao;

import edu.usc.marketplace.exception.*;
import edu.usc.marketplace.model.*;
import edu.usc.marketplace.service.NotificationService;
import edu.usc.marketplace.service.OwnershipGuard;
import edu.usc.marketplace.storage.FileStorageService;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** Listing mutations serialize on the same listing row as edits and moderation. */
public class ListingActions extends ListingDAO {
    private static final Logger LOG = Logger.getLogger(ListingActions.class.getName());
    private static final String STALE = "deleted_by_admin = FALSE AND status IN ('AVAILABLE','PENDING','INACTIVE') "
            + "AND last_activity_at <= NOW() - INTERVAL 60 DAY";
    private final NotificationService notifications;
    private final FileStorageService storage;

    public ListingActions() {
        this(Database.get(), FileStorageService.get());
    }

    public ListingActions(Database db, FileStorageService storage) {
        super(db);
        this.storage = storage;
        notifications = new NotificationService(db);
    }

    private Listing lock(Connection c, int id) throws SQLException {
        Listing l = findForUpdate(c, id);
        if (l == null || l.isDeletedByAdmin()) throw new NotFoundException("Listing not found.");
        return l;
    }

    public record StatusResult(ListingStatus status, int version) {}

    static void checkChange(Member seller, Listing l, ListingStatus status, int version, Integer buyer, UploadedFile proof) {
        OwnershipGuard.requireOwner(seller, l.getSellerId());
        if (l.getVersion() != version) throw new ConflictException("Refresh required");
        if (l.getBuyerId() != null && ((buyer != null && !buyer.equals(l.getBuyerId())) || proof != null)) {
            throw new ValidationException("The original buyer and payment proof must be kept.");
        }
        if (l.getStatus() == ListingStatus.EXPIRED && status != ListingStatus.AVAILABLE) {
            throw new ValidationException("Reactivate an expired listing as Available first.");
        }
    }

    public StatusResult change(Member seller, int id, ListingStatus status, int version, Integer buyer, UploadedFile proof) {
        if (status == null || status == ListingStatus.EXPIRED) throw new ValidationException("Choose a seller status.");
        String[] staged = new String[1];
        List<Integer> notified = new ArrayList<>();
        try {
            StatusResult result = db.inTransaction(c -> {
                Listing l = lock(c, id);
                checkChange(seller, l, status, version, buyer, proof);
                if (status == l.getStatus()) return new StatusResult(status, version);
                boolean firstSale = status == ListingStatus.SOLD && l.getBuyerId() == null;
                if (firstSale) {
                    if (!l.getStatus().canMessage()) throw new ConflictException("Make the listing Available before recording a sale.");
                    if (buyer == null || buyer == seller.getId() || queryLong(c,
                            "SELECT COUNT(*) FROM conversations c WHERE c.listing_id=? AND c.buyer_id=? AND c.seller_id=? "
                            + "AND EXISTS (SELECT 1 FROM messages m WHERE m.conversation_id=c.conversation_id AND m.sender_id=c.buyer_id)",
                            id, buyer, seller.getId()) == 0) throw new ValidationException("Choose a buyer from this listing's conversations.");
                    if (proof == null) throw new ValidationException("Select a JPG, PNG or PDF payment proof.");
                    try {
                        staged[0] = storage.saveProof(proof.fileName(), proof.stream());
                    } catch (IOException ex) {
                        throw new UncheckedIOException(ex);
                    }
                    insert(c, "INSERT INTO payment_proofs (listing_id,uploader_id,storage_key,detected_type,byte_size) VALUES (?,?,?,?,?)",
                            id, seller.getId(), staged[0], storage.contentType(java.nio.file.Path.of(staged[0])), proof.size());
                    if (!markSold(c, id, buyer, staged[0], version)) throw new ConflictException("Refresh required");
                } else {
                    update(c, "UPDATE listings SET status=?, version=version+1, last_activity_at=NOW() WHERE listing_id=?", status, id);
                }
                notified.addAll(recordChange(c, l, version + 1, status, firstSale ? buyer : null));
                return new StatusResult(status, version + 1);
            });
            notifications.push(notified);
            return result;
        } catch (RuntimeException ex) {
            if (staged[0] != null) {
                try { storage.deleteProof(staged[0]); }
                catch (IOException cleanup) { ex.addSuppressed(cleanup); }
            }
            throw ex;
        }
    }

    /** before is the locked row as it was before the status change. Returns who was notified, for push(). */
    private List<Integer> recordChange(Connection c, Listing before, int version, ListingStatus status, Integer firstBuyer)
            throws SQLException {
        int id = before.getId();
        String link = NotificationService.link(id);
        insert(c, "INSERT INTO listing_events (listing_id,version,event_type) VALUES (?,?,'ListingStatusChanged')", id, version);
        Listing after = findById(c, id);
        List<Integer> notified = new ArrayList<>(notifications.onListingChanged(c, before, after));
        if (status == ListingStatus.EXPIRED) {
            notifications.notifyUser(c, before.getSellerId(), NotificationType.LISTING_EXPIRED, id,
                    "Your listing \"" + before.getTitle() + "\" expired after 60 days without activity.", link);
            notified.add(before.getSellerId());
        }
        if (firstBuyer != null) {
            insert(c, "INSERT INTO listing_events (listing_id,version,event_type,recipient_id) VALUES (?,?,'BuyerReviewRequested',?)",
                    id, version, firstBuyer);
            notifications.notifyUser(c, firstBuyer, NotificationType.REVIEW_REQUEST, id,
                    "Your purchase of \"" + before.getTitle() + "\" is complete. You can review the seller.",
                    "review.html?listing=" + id);
            notified.add(firstBuyer);
        }
        return notified;
    }

    public void expireInactiveListings() {
        int afterId = 0;
        while (true) {
            final int cursor = afterId;
            List<Integer> ids = db.inTransaction(c -> {
                var batch = new java.util.ArrayList<Integer>();
                try (var ps = c.prepareStatement("SELECT listing_id FROM listings WHERE " + STALE
                        + " AND listing_id > ? ORDER BY listing_id LIMIT 100")) {
                    ps.setInt(1, cursor);
                    try (var rows = ps.executeQuery()) { while (rows.next()) batch.add(rows.getInt(1)); }
                }
                return batch;
            });
            if (ids.isEmpty()) return;
            for (int id : ids) {
                afterId = id;
                try {
                    notifications.push(db.inTransaction(c -> {
                        Listing l = findForUpdate(c, id);
                        if (l != null && update(c, "UPDATE listings SET status='EXPIRED',version=version+1 WHERE listing_id=? AND " + STALE, id) == 1) {
                            return recordChange(c, l, l.getVersion()+1, ListingStatus.EXPIRED, null);
                        }
                        return List.<Integer>of();
                    }));
                } catch (RuntimeException ex) {
                    LOG.log(java.util.logging.Level.WARNING, "Could not expire listing " + id, ex);
                }
            }
        }
    }
}
