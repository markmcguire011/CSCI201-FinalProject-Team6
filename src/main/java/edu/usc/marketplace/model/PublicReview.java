package edu.usc.marketplace.model;

import java.time.LocalDateTime;

/**
 * A review as the browser sees it (section 13).
 *
 * For an anonymous review reviewerId is null, and Gson leaves null fields out of the JSON, so the reviewer's id
 * is not in the answer at all and the seller cannot find out who wrote it.
 *
 * @param reviewerName the reviewer's name, or "Anonymous USC buyer"
 */
public record PublicReview(int id, int stars, String comment, LocalDateTime createdAt, Integer reviewerId,
                           String reviewerName, String listingTitle) {

    public static final String ANONYMOUS = "Anonymous USC buyer";

    public static PublicReview from(Review r) {
        boolean anonymous = r.isAnonymous();
        return new PublicReview(r.getId(), r.getStars(), r.getComment(), r.getCreatedAt(),
                anonymous ? null : r.getReviewerId(), anonymous ? ANONYMOUS : r.getReviewerName(), r.getListingTitle());
    }
}
