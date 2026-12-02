package edu.usc.marketplace.dao;

import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.model.Review;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

/** Reads and writes the reviews table: one review per sale, optionally anonymous (section 13). */
public class ReviewDAO extends BaseDAO<Review> {

    public static final String ALREADY_REVIEWED = "You've already reviewed this sale.";

    public ReviewDAO(Database db) {
        super(db);
    }

    public ReviewDAO() {
        super();
    }

    @Override
    protected Review mapRow(ResultSet rs) throws SQLException {
        Review r = new Review();
        r.setId(rs.getInt("review_id"));
        r.setListingId(rs.getInt("listing_id"));
        r.setReviewerId(rs.getInt("reviewer_id"));
        r.setReviewedUserId(rs.getInt("reviewed_user_id"));
        r.setStars(rs.getInt("stars"));
        r.setComment(rs.getString("comment"));
        r.setAnonymous(rs.getBoolean("anonymous"));
        r.setDeletedByAdmin(rs.getBoolean("deleted_by_admin"));
        r.setCreatedAt(time(rs, "created_at"));
        // The reviewer's name is only filled in when the review is not anonymous.
        r.setReviewerName(r.isAnonymous() ? null : rs.getString("reviewer_name"));
        r.setListingTitle(rs.getString("listing_title"));
        return r;
    }

    /** Inside the submit transaction. A second review of the same sale hits the unique listing_id. */
    public int insert(Connection c, Review r) throws SQLException {
        try {
            return insert(c, "INSERT INTO reviews (listing_id, reviewer_id, reviewed_user_id, stars, comment, anonymous) "
                            + "VALUES (?, ?, ?, ?, ?, ?)",
                    r.getListingId(), r.getReviewerId(), r.getReviewedUserId(), r.getStars(), r.getComment(), r.isAnonymous());
        } catch (SQLException e) {
            if (e.getErrorCode() == 1062) throw new ConflictException(ALREADY_REVIEWED);   // MySQL duplicate key
            throw e;
        }
    }

    public Review findByListing(int listingId) {
        return queryOne(SELECT + "WHERE r.listing_id = ?", listingId);
    }

    public Review findByListing(Connection c, int listingId) throws SQLException {
        return queryOne(c, SELECT + "WHERE r.listing_id = ?", listingId);
    }

    /** Locks the review so two administrators cannot remove it (and subtract its stars) twice. */
    public Review findForUpdate(Connection c, int reviewId) throws SQLException {
        return queryOne(c, SELECT + "WHERE r.review_id = ? FOR UPDATE OF r", reviewId);
    }

    /** Reviews shown on a user's profile, newest first. Reviews removed by an administrator are left out. */
    public List<Review> findForUser(int reviewedUserId) {
        return queryList(SELECT + "WHERE r.reviewed_user_id = ? AND r.deleted_by_admin = FALSE "
                + "ORDER BY r.created_at DESC, r.review_id DESC", reviewedUserId);
    }

    public int count(Connection c, int reviewedUserId) throws SQLException {
        return (int) queryLong(c, "SELECT COUNT(*) FROM reviews WHERE reviewed_user_id = ? AND deleted_by_admin = FALSE", reviewedUserId);
    }

    /** Administrator removes a review (soft delete), saving who, when and why. False if it was already removed. */
    public boolean deleteByAdmin(Connection c, int reviewId, int adminId, String reason) throws SQLException {
        return update(c, "UPDATE reviews SET deleted_by_admin = TRUE, deleted_at = NOW(), deleted_by = ?, delete_reason = ? "
                + "WHERE review_id = ? AND deleted_by_admin = FALSE", adminId, reason, reviewId) == 1;
    }

    private static final String SELECT =
            "SELECT r.*, u.full_name AS reviewer_name, l.title AS listing_title FROM reviews r "
            + "JOIN users u ON u.user_id = r.reviewer_id JOIN listings l ON l.listing_id = r.listing_id ";
}
