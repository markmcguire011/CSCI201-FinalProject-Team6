package section13;

import edu.usc.marketplace.dao.UserRatingDAO;
import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.exception.ForbiddenException;
import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.AccountType;
import edu.usc.marketplace.model.Member;
import edu.usc.marketplace.model.PublicReview;
import edu.usc.marketplace.model.RatingSummary;
import edu.usc.marketplace.service.ReviewService;
import listingsupport.ListingDatabaseFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;

import static edu.usc.marketplace.model.ListingStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 13: submitting, showing and removing reviews, and keeping rating_sum / rating_count in step. */
@EnabledIfEnvironmentVariable(named = "MARKETPLACE_TEST_MYSQL_PORT", matches = "[0-9]+")
class ReviewsDatabaseTest extends ListingDatabaseFixture {
    private static final int ADMIN = 3;
    private final Member buyerMember = new Member(buyer, "Taylor Lee", null, AccountType.STUDENT, true);
    private final Member other = new Member(3, "Alex Kim", null, AccountType.STUDENT, true);
    private ReviewService reviews;

    @BeforeEach
    void service() {
        reviews = new ReviewService(db);
    }

    private int soldTo(int buyerId, String title) throws Exception {
        int id = listing(title, 20, AVAILABLE);
        execute("UPDATE listings SET status='SOLD', buyer_id=? WHERE listing_id=?", buyerId, id);
        return id;
    }

    @Test void theBuyerReviewsOnceAndTheSellersRatingUpdates() throws Exception {
        int first = soldTo(buyer, "Desk");
        int second = soldTo(buyer, "Lamp");
        assertEquals("No reviews yet", reviews.ratingFor(seller.getId()).display());

        reviews.submit(buyerMember, first, 5, "  Great seller  ", false);
        RatingSummary after = reviews.submit(buyerMember, second, 4, "", true);
        assertEquals("4.5 (2 reviews)", after.display());
        assertEquals(after, new UserRatingDAO(db).get(seller.getId()));

        ConflictException again = assertThrows(ConflictException.class, () -> reviews.submit(buyerMember, first, 1, null, false));
        assertEquals("You've already reviewed this sale.", again.getMessage());
        assertEquals("4.5 (2 reviews)", reviews.ratingFor(seller.getId()).display());
        assertEquals(2, count("SELECT COUNT(*) FROM notifications WHERE user_id=1 AND type='NEW_REVIEW'"));
    }

    @Test void reviewsAreNewestFirstAndAnonymousOnesHideTheReviewer() throws Exception {
        reviews.submit(buyerMember, soldTo(buyer, "Desk"), 5, "Great seller", false);
        reviews.submit(buyerMember, soldTo(buyer, "Lamp"), 3, null, true);
        execute("UPDATE reviews SET created_at = NOW() - INTERVAL 1 DAY WHERE stars = 5");

        List<PublicReview> shown = reviews.reviewsFor(seller.getId());
        assertEquals(2, shown.size());
        assertEquals(PublicReview.ANONYMOUS, shown.get(0).reviewerName());
        assertNull(shown.get(0).reviewerId());
        assertNull(shown.get(0).comment());
        assertEquals("Lamp", shown.get(0).listingTitle());
        assertEquals("Taylor Lee", shown.get(1).reviewerName());
        assertEquals(buyer, shown.get(1).reviewerId());
        assertEquals("Great seller", shown.get(1).comment());
    }

    @Test void onlyTheBuyerOfASoldListingCanReviewWithValidStarsAndComment() throws Exception {
        int sold = soldTo(buyer, "Desk");
        int available = listing("Chair", 10, AVAILABLE);
        assertThrows(ForbiddenException.class, () -> reviews.submit(other, sold, 5, null, false));
        assertThrows(ForbiddenException.class, () -> reviews.submit(buyerMember, available, 5, null, false));
        assertThrows(NotFoundException.class, () -> reviews.submit(buyerMember, 9999, 5, null, false));

        ValidationException noStars = assertThrows(ValidationException.class, () -> reviews.submit(buyerMember, sold, null, null, false));
        assertTrue(noStars.getFieldErrors().containsKey("stars"));
        assertThrows(ValidationException.class, () -> reviews.submit(buyerMember, sold, 6, null, false));
        ValidationException longComment = assertThrows(ValidationException.class,
                () -> reviews.submit(buyerMember, sold, 4, "x".repeat(501), false));
        assertTrue(longComment.getFieldErrors().containsKey("comment"));
        reviews.submit(buyerMember, sold, 4, "x".repeat(500), false);   // exactly 500 is fine
        assertEquals(1, count("SELECT COUNT(*) FROM reviews"));
    }

    @Test void theReviewPageKnowsWhetherTheSaleWasAlreadyReviewed() throws Exception {
        int sold = soldTo(buyer, "Desk");
        ReviewService.ReviewTarget before = reviews.target(buyerMember, sold);
        assertEquals("Desk", before.title());
        assertEquals("Sam Park", before.sellerName());
        assertFalse(before.alreadyReviewed());
        reviews.submit(buyerMember, sold, 5, null, false);
        assertTrue(reviews.target(buyerMember, sold).alreadyReviewed());
        assertThrows(ForbiddenException.class, () -> reviews.target(other, sold));
    }

    @Test void anAdministratorRemovesAReviewWithAReason() throws Exception {
        reviews.submit(buyerMember, soldTo(buyer, "Desk"), 5, "Great", false);
        reviews.submit(buyerMember, soldTo(buyer, "Lamp"), 2, "Late", false);
        int lamp = (int) count("SELECT review_id FROM reviews WHERE stars = 2");

        assertThrows(ValidationException.class, () -> reviews.deleteByAdmin(ADMIN, lamp, "  "));
        reviews.deleteByAdmin(ADMIN, lamp, "Personal attack");

        assertEquals("5.0 (1 review)", reviews.ratingFor(seller.getId()).display());
        assertEquals(1, reviews.reviewsFor(seller.getId()).size());
        assertEquals(1, count("SELECT COUNT(*) FROM reviews WHERE deleted_by=3 AND delete_reason='Personal attack' AND deleted_at IS NOT NULL"));
        assertEquals(1, count("SELECT COUNT(*) FROM notifications WHERE user_id=2 AND type='REVIEW_REMOVED' AND text LIKE '%Personal attack%'"));

        assertThrows(ConflictException.class, () -> reviews.deleteByAdmin(ADMIN, lamp, "Again"));
        assertEquals("5.0 (1 review)", reviews.ratingFor(seller.getId()).display());   // stars only come off once
        assertThrows(NotFoundException.class, () -> reviews.deleteByAdmin(ADMIN, 9999, "Missing"));
    }

    @Test void ratingSummaryRoundsToOneDecimal() {
        assertEquals("No reviews yet", RatingSummary.of(0, 0).display());
        assertNull(RatingSummary.of(0, 0).average());
        assertEquals("4.3 (3 reviews)", RatingSummary.of(13, 3).display());
        assertEquals("4.0 (1 review)", RatingSummary.of(4, 1).display());
    }
}
