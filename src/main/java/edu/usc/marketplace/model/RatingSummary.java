package edu.usc.marketplace.model;

/**
 * A user's rating (section 13), from users.rating_sum and users.rating_count.
 *
 * @param average the average rounded to one decimal, or null when there are no reviews yet
 * @param count   how many reviews count toward it (removed reviews do not)
 * @param display e.g. "4.5 (6 reviews)", "5.0 (1 review)" or "No reviews yet"
 */
public record RatingSummary(Double average, int count, String display) {

    public static RatingSummary of(int sum, int count) {
        if (count <= 0) return new RatingSummary(null, 0, "No reviews yet");
        double average = Math.round(sum * 10.0 / count) / 10.0;
        return new RatingSummary(average, count, display(average, count));
    }

    /** One decimal, e.g. 4.0 not 4. */
    public static String display(double average, int count) {
        return String.format(java.util.Locale.US, "%.1f (%d %s)", average, count, count == 1 ? "review" : "reviews");
    }
}
