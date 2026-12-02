package edu.usc.marketplace.dao;

import edu.usc.marketplace.model.RatingSummary;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * users.rating_sum and users.rating_count (section 13). They change in the same transaction as the review
 * they count, so they always match the reviews that are not removed.
 */
public class UserRatingDAO extends BaseDAO<RatingSummary> {

    public UserRatingDAO(Database db) {
        super(db);
    }

    public UserRatingDAO() {
        super();
    }

    @Override
    protected RatingSummary mapRow(ResultSet rs) throws SQLException {
        return RatingSummary.of(rs.getInt("rating_sum"), rs.getInt("rating_count"));
    }

    /** "No reviews yet" for a user with no reviews (or no such user). */
    public RatingSummary get(int userId) {
        RatingSummary s = queryOne("SELECT rating_sum, rating_count FROM users WHERE user_id = ?", userId);
        return s == null ? RatingSummary.of(0, 0) : s;
    }

    public RatingSummary get(Connection c, int userId) throws SQLException {
        RatingSummary s = queryOne(c, "SELECT rating_sum, rating_count FROM users WHERE user_id = ?", userId);
        return s == null ? RatingSummary.of(0, 0) : s;
    }

    /** A new review: add its stars and 1 review. */
    public void add(Connection c, int userId, int stars) throws SQLException {
        update(c, "UPDATE users SET rating_sum = rating_sum + ?, rating_count = rating_count + 1 WHERE user_id = ?", stars, userId);
    }

    /** A removed review: take its stars and 1 review back off. */
    public void subtract(Connection c, int userId, int stars) throws SQLException {
        update(c, "UPDATE users SET rating_sum = GREATEST(rating_sum - ?, 0), rating_count = GREATEST(rating_count - 1, 0) "
                + "WHERE user_id = ?", stars, userId);
    }
}
