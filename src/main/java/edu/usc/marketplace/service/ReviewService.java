package edu.usc.marketplace.service;

import edu.usc.marketplace.dao.Database;
import edu.usc.marketplace.dao.ListingDAO;
import edu.usc.marketplace.dao.ReviewDAO;
import edu.usc.marketplace.dao.UserRatingDAO;
import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.exception.ForbiddenException;
import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.Listing;
import edu.usc.marketplace.model.ListingStatus;
import edu.usc.marketplace.model.Member;
import edu.usc.marketplace.model.NotificationType;
import edu.usc.marketplace.model.PublicReview;
import edu.usc.marketplace.model.RatingSummary;
import edu.usc.marketplace.model.Review;
import edu.usc.marketplace.live.BroadcastService;
import edu.usc.marketplace.live.LiveEvent;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Ratings and reviews (section 13).
 *
 * Only the buyer recorded on a Sold listing can review it, once. The review and the seller's rating_sum and
 * rating_count change in one transaction, so the rating always matches the reviews.
 */
public class ReviewService {
    public static final int MAX_COMMENT = 500;
    public static final int MAX_REASON = 300;

    public static final String NOT_FOUND = "This sale could not be found.";
    public static final String NOT_BUYER = "Only the buyer of this sale can review it.";
    public static final String NOT_SOLD = "This listing hasn't been marked Sold yet.";
    public static final String REVIEW_NOT_FOUND = "That review could not be found.";
    public static final String ALREADY_REMOVED = "This review was already removed.";

    private final Database db;
    private final ReviewDAO reviews;
    private final UserRatingDAO ratings;
    private final ListingDAO listings;
    private final NotificationService notifications;

    public ReviewService() {
        this(Database.get());
    }

    public ReviewService(Database db) {
        this.db = db;
        this.reviews = new ReviewDAO(db);
        this.ratings = new UserRatingDAO(db);
        this.listings = new ListingDAO(db);
        this.notifications = new NotificationService(db);
    }

    /** What the Review page shows above the form. alreadyReviewed means the form is replaced by a message. */
    public record ReviewTarget(int listingId, String title, int sellerId, String sellerName, boolean alreadyReviewed) {}

    public ReviewTarget target(Member buyer, int listingId) {
        return db.inTransaction(c -> {
            Listing l = checkBuyer(buyer, listingFor(c, listingId, false));
            return new ReviewTarget(l.getId(), l.getTitle(), l.getSellerId(), l.getSellerName(),
                    reviews.findByListing(c, listingId) != null);
        });
    }

    /** Checks and saves the review. Returns the seller's new rating. */
    public RatingSummary submit(Member buyer, int listingId, Integer stars, String comment, boolean anonymous) {
        String text = comment == null || comment.isBlank() ? null : comment.trim();
        Map<String, String> errors = new LinkedHashMap<>();
        if (stars == null || stars < 1 || stars > 5) errors.put("stars", "Choose 1 to 5 stars.");
        if (text != null && text.length() > MAX_COMMENT) errors.put("comment", "Keep the comment to " + MAX_COMMENT + " characters or less.");
        if (!errors.isEmpty()) throw new ValidationException(Validator.FIX_FIELDS, errors);

        Review review = new Review();
        review.setListingId(listingId);
        review.setReviewerId(buyer.getId());
        review.setStars(stars);
        review.setComment(text);
        review.setAnonymous(anonymous);

        int[] seller = new int[1];
        RatingSummary rating = db.inTransaction(c -> {
            // Lock the listing so the check and the insert see the same buyer and status.
            Listing l = checkBuyer(buyer, listingFor(c, listingId, true));
            seller[0] = l.getSellerId();
            review.setReviewedUserId(l.getSellerId());
            reviews.insert(c, review);   // 409 "You've already reviewed this sale." on a second review
            ratings.add(c, l.getSellerId(), stars);
            String who = anonymous ? PublicReview.ANONYMOUS : buyer.getFullName();
            notifications.notifyUser(c, l.getSellerId(), NotificationType.NEW_REVIEW, l.getId(),
                    who + " gave you " + stars + (stars == 1 ? " star" : " stars") + " for \"" + l.getTitle() + "\".",
                    profileLink(l.getSellerId()));
            return ratings.get(c, l.getSellerId());
        });
        notifications.push(List.of(seller[0]));
        publishRating(seller[0]);
        return rating;
    }

    /** The reviews on a profile, newest first, without removed ones. */
    public List<PublicReview> reviewsFor(int userId) {
        return reviews.findForUser(userId).stream().map(PublicReview::from).toList();
    }

    public RatingSummary ratingFor(int userId) {
        return ratings.get(userId);
    }

    /** An administrator removes a review: it is hidden, its stars come off the rating, and the reviewer is told why. */
    public void deleteByAdmin(int adminId, int reviewId, String reason) {
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) throw new ValidationException(Validator.FIX_FIELDS, Map.of("reason", "Give a reason for removing the review."));
        if (why.length() > MAX_REASON) {
            throw new ValidationException(Validator.FIX_FIELDS, Map.of("reason", "Keep the reason to " + MAX_REASON + " characters or less."));
        }

        Review removed = db.inTransaction(c -> {
            Review r = reviews.findForUpdate(c, reviewId);
            if (r == null) throw new NotFoundException(REVIEW_NOT_FOUND);
            if (r.isDeletedByAdmin() || !reviews.deleteByAdmin(c, reviewId, adminId, why)) throw new ConflictException(ALREADY_REMOVED);
            ratings.subtract(c, r.getReviewedUserId(), r.getStars());
            notifications.notifyUser(c, r.getReviewerId(), NotificationType.REVIEW_REMOVED, r.getListingId(),
                    "Your review of \"" + r.getListingTitle() + "\" was removed by an administrator. Reason: " + why, null);
            return r;
        });
        notifications.push(List.of(removed.getReviewerId()));
        publishRating(removed.getReviewedUserId());
    }

    /** A rating changed. Ratings are public, so every open tab hears it and reloads what shows it. */
    private static void publishRating(int userId) {
        BroadcastService.broadcastAll(new LiveEvent("rating.updated", Map.of("userId", userId)));
    }

    public static String profileLink(int userId) {
        return "profile.html?id=" + userId;
    }

    private Listing listingFor(Connection c, int listingId, boolean lock) throws SQLException {
        Listing l = lock ? listings.findForUpdate(c, listingId) : listings.findById(c, listingId);
        if (l == null || l.isDeletedByAdmin()) throw new NotFoundException(NOT_FOUND);
        return l;
    }

    private static Listing checkBuyer(Member buyer, Listing l) {
        if (l.getBuyerId() == null || l.getBuyerId() != buyer.getId()) throw new ForbiddenException(NOT_BUYER);
        if (l.getStatus() != ListingStatus.SOLD) throw new ConflictException(NOT_SOLD);
        return l;
    }
}
