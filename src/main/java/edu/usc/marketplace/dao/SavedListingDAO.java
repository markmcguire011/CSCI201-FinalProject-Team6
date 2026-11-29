package edu.usc.marketplace.dao;

import edu.usc.marketplace.model.Listing;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** Reads and writes the saved_listings table (the heart button). The primary key keeps one row per user and listing. */
public class SavedListingDAO extends BaseDAO<Listing> {
    private final ListingDAO listings;

    public SavedListingDAO(Database db) {
        super(db);
        listings = new ListingDAO(db);
    }

    public SavedListingDAO() {
        this(Database.get());
    }

    @Override
    protected Listing mapRow(ResultSet rs) throws SQLException {
        return listings.mapRow(rs);
    }

    /** Saving twice keeps the first row and its saved_at, so a double click is harmless. */
    public void save(Connection c, int userId, int listingId) throws SQLException {
        update(c, "INSERT INTO saved_listings (user_id, listing_id) VALUES (?, ?) ON DUPLICATE KEY UPDATE saved_at = saved_at",
                userId, listingId);
    }

    public void unsave(int userId, int listingId) {
        update("DELETE FROM saved_listings WHERE user_id = ? AND listing_id = ?", userId, listingId);
    }

    public boolean isSaved(Connection c, int userId, int listingId) throws SQLException {
        return queryLong(c, "SELECT COUNT(*) FROM saved_listings WHERE user_id = ? AND listing_id = ?", userId, listingId) > 0;
    }

    /**
     * The Saved page, most recently saved first. Every status is included, and so are listings removed by an
     * administrator: the page shows those as "No longer available".
     */
    public List<Listing> listFor(int userId) {
        return queryList(
                "SELECT l.*, u.full_name AS seller_name, "
                + "(SELECT p.file_path FROM listing_photos p WHERE p.listing_id = l.listing_id ORDER BY p.sort_order LIMIT 1) AS cover_photo, "
                + "(SELECT AVG(stars) FROM reviews WHERE reviewed_user_id = l.seller_id AND deleted_by_admin = FALSE) AS seller_rating "
                + "FROM saved_listings s JOIN listings l ON l.listing_id = s.listing_id JOIN users u ON u.user_id = l.seller_id "
                + "WHERE s.user_id = ? ORDER BY s.saved_at DESC, l.listing_id DESC", userId);
    }
}
