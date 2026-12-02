package edu.usc.marketplace.servlet;

import edu.usc.marketplace.exception.AuthException;
import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.Member;
import edu.usc.marketplace.service.ReviewService;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * Ratings and reviews (section 13).
 *
 *   GET  /api/reviews?userId=N      anyone: {rating, reviews} for a profile, newest first
 *   GET  /api/reviews?listingId=N   the buyer: what the Review page is about {listingId, title, sellerId, sellerName, alreadyReviewed}
 *   POST /api/reviews               the buyer: {listingId, stars, comment, anonymous}; answers the seller's new rating
 *
 * AuthFilter treats POST as REVIEW (verified, not suspended). GET is browsing, so the listingId form checks the login here.
 */
@WebServlet("/api/reviews")
public class ReviewServlet extends BaseServlet {
    private static final long serialVersionUID = 1L;

    private transient ReviewService reviews;

    public ReviewServlet() {
    }

    public ReviewServlet(ReviewService reviews) {
        this.reviews = reviews;
    }

    @Override
    public void init() {
        if (reviews == null) reviews = new ReviewService();
    }

    private static final class ReviewForm {
        Integer listingId;
        Integer stars;
        String comment;
        boolean anonymous;
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Integer listingId = intParam(req, "listingId", null);
        if (listingId != null) {
            sendJson(resp, reviews.target(member(req), listingId));
            return;
        }
        Integer userId = intParam(req, "userId", null);
        if (userId == null || userId <= 0) throw new NotFoundException("Page not found.");
        sendJson(resp, Map.of("rating", reviews.ratingFor(userId), "reviews", reviews.reviewsFor(userId)));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        Member buyer = member(req);
        ReviewForm form = readJson(req, ReviewForm.class);
        if (form.listingId == null) throw new ValidationException(ReviewService.NOT_FOUND);
        sendJson(resp, Map.of("rating", reviews.submit(buyer, form.listingId, form.stars, form.comment, form.anonymous)));
    }

    private static Member member(HttpServletRequest req) {
        if (!(SessionUtil.visitor(req) instanceof Member m)) throw new AuthException(SessionUtil.LOGIN_REQUIRED);
        return m;
    }
}
