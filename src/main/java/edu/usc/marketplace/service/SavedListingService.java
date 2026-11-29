package edu.usc.marketplace.service;

import edu.usc.marketplace.dao.Database;
import edu.usc.marketplace.dao.ListingDAO;
import edu.usc.marketplace.dao.SavedListingDAO;
import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.exception.ForbiddenException;
import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.model.Listing;

import java.util.List;

/** The heart button and the Saved page (section 10). */
public class SavedListingService {
    public static final String UNAVAILABLE = "This listing is no longer available.";

    private final Database db;
    private final ListingDAO listings;
    private final SavedListingDAO saved;

    public SavedListingService(Database db) {
        this.db = db;
        listings = new ListingDAO(db);
        saved = new SavedListingDAO(db);
    }

    public SavedListingService() {
        this(Database.get());
    }

    /**
     * Saves a listing someone else is selling that is still public. The listing row is locked first, the same
     * lock a price or status change takes, so the saver is either notified of that change or sees it already.
     */
    public void save(int userId, int listingId) {
        db.inTransaction(c -> {
            Listing l = listings.findForUpdate(c, listingId);
            if (l == null || l.isDeletedByAdmin()) throw new NotFoundException("Listing not found.");
            if (l.getSellerId() == userId) throw new ForbiddenException("You can't save your own listing.");
            if (!l.getStatus().isPublic()) throw new ConflictException(UNAVAILABLE);
            saved.save(c, userId, listingId);
            return null;
        });
    }

    /** Always allowed, also for a listing that is no longer available. Unsaving twice is harmless. */
    public void unsave(int userId, int listingId) {
        saved.unsave(userId, listingId);
    }

    /** Newest first, including listings that are no longer available (see isAvailable). */
    public List<Listing> savedPage(int userId) {
        return saved.listFor(userId);
    }

    /** Sold and Pending listings stay viewable; Inactive, Expired and removed ones are "No longer available". */
    public static boolean isAvailable(Listing l) {
        return !l.isDeletedByAdmin() && l.getStatus().isPublic();
    }
}
