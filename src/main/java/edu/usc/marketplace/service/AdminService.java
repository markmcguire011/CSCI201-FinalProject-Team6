package edu.usc.marketplace.service;

import edu.usc.marketplace.dao.Database;
import edu.usc.marketplace.dao.ListingDAO;
import edu.usc.marketplace.dao.ReportDAO;
import edu.usc.marketplace.dao.UserDAO;
import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.Listing;
import edu.usc.marketplace.model.NotificationType;
import edu.usc.marketplace.model.Report;
import edu.usc.marketplace.model.ReportAction;
import edu.usc.marketplace.model.ReportReason;
import edu.usc.marketplace.model.ReportStatus;
import edu.usc.marketplace.model.TargetType;
import edu.usc.marketplace.model.User;

import java.sql.Connection;
import java.sql.SQLException;

import java.time.LocalDateTime;

/**
 * What an administrator can do (section 3): resolve a report by hiding the listing, suspending the user for
 * 7 days or permanently, or dismissing it; and remove a review.
 *
 * Resolving a report runs as one transaction. The report row is locked first, so if two administrators
 * click at the same moment only one action is saved, and if anything fails nothing is changed.
 */
public class AdminService {
    /** A permanent suspension is stored as a date nobody will reach. */
    public static final LocalDateTime PERMANENT = LocalDateTime.of(9999, 12, 31, 0, 0);
    public static final int SUSPEND_DAYS = 7;

    public static final String ALREADY_HANDLED = "Another administrator already handled this report";
    public static final String ONLY_LISTINGS = "Only a reported listing can be hidden.";
    public static final String LISTING_NOT_FOUND = "That listing could not be found.";
    public static final String USER_NOT_FOUND = "That user could not be found.";
    public static final String OWN_ACCOUNT = "You can't suspend your own account.";

    private final Database db;
    private final ReportDAO reports;
    private final ListingDAO listings;
    private final UserDAO users;
    private final NotificationService notifications;

    public AdminService() {
        this(Database.get());
    }

    public AdminService(Database db) {
        this.db = db;
        this.reports = new ReportDAO(db);
        this.listings = new ListingDAO(db);
        this.users = new UserDAO(db);
        this.notifications = new NotificationService(db);
    }

    /** When a suspension that starts now would end. Only the two Suspend actions have an end. */
    public static LocalDateTime suspensionEnd(ReportAction action, LocalDateTime now) {
        switch (action) {
            case SUSPEND_7_DAYS:
                return now.plusDays(SUSPEND_DAYS);
            case SUSPEND_PERMANENT:
                return PERMANENT;
            default:
                throw new IllegalArgumentException(action + " is not a suspension");
        }
    }

    /** Only an Open report can be resolved. */
    public static void checkCanResolve(ReportStatus status) {
        if (status != ReportStatus.OPEN) throw new IllegalStateException(ALREADY_HANDLED);
    }

    /**
     * Carries out the administrator's choice and marks the report Resolved, saving who handled it,
     * what they did and when. Returns the report as it is after the change.
     */
    public Report resolveReport(int adminId, int reportId, ReportAction action, LocalDateTime now) {
        if (action == null) throw new ValidationException("Choose Hide, Suspend or Dismiss.");

        Integer notified = db.inTransaction(c -> {
            // FOR UPDATE: a second administrator waits here until this transaction ends.
            Report report = reports.findForUpdate(c, reportId);
            if (report == null) throw new NotFoundException("That report could not be found.");
            try {
                checkCanResolve(ReportStatus.valueOf(report.getStatus()));
            } catch (IllegalStateException e) {
                throw new ConflictException(ALREADY_HANDLED);
            }

            boolean aboutListing = TargetType.LISTING.name().equals(report.getTargetType());
            Listing listing = aboutListing ? listings.findForUpdate(c, report.getTargetId()) : null;
            Integer seller = null;   // notified of the removal

            switch (action) {
                case HIDE_LISTING:
                    if (!aboutListing) throw new ValidationException(ONLY_LISTINGS);
                    if (listing == null) throw new NotFoundException(LISTING_NOT_FOUND);
                    seller = removeListing(c, listing, ReportReason.valueOf(report.getReason()).getLabel());
                    break;
                case SUSPEND_7_DAYS:
                case SUSPEND_PERMANENT:
                    // A report about a listing suspends the person who posted it.
                    if (aboutListing && listing == null) throw new NotFoundException(LISTING_NOT_FOUND);
                    suspend(c, adminId, aboutListing ? listing.getSellerId() : report.getTargetId(), action, now);
                    break;
                case DISMISS:
                    break;   // nothing changes except the report itself
            }

            if (!reports.resolve(c, reportId, adminId, action.name())) throw new ConflictException(ALREADY_HANDLED);
            return seller;
        });
        if (notified != null) notifications.push(java.util.List.of(notified));
        return reports.findById(reportId);
    }

    /**
     * Hides a listing from the feed, search, saved lists and the seller's profile, and tells the seller why.
     * Returns the seller's id, or null when the listing was already removed (a second report about the same
     * listing): then nothing changes and the seller is not notified twice.
     */
    Integer removeListing(Connection c, Listing listing, String reason) throws SQLException {
        if (listing.isDeletedByAdmin()) return null;
        listings.deleteByAdmin(c, listing.getId());
        notifications.notifyUser(c, listing.getSellerId(), NotificationType.LISTING_REMOVED, listing.getId(),
                "Your listing \"" + listing.getTitle() + "\" was removed by an administrator. Reason: " + reason + ".",
                null);
        return listing.getSellerId();
    }

    /**
     * Suspends a user for 7 days or permanently. A suspension is never made shorter: a 7-day suspension on a
     * user who is already suspended for longer (for example permanently) leaves the longer one in place.
     * Administrators cannot suspend their own account, which would lock them out of the dashboard.
     */
    void suspend(Connection c, int adminId, int userId, ReportAction action, LocalDateTime now) throws SQLException {
        if (userId == adminId) throw new ValidationException(OWN_ACCOUNT);
        User user = users.findForUpdate(c, userId);
        if (user == null) throw new NotFoundException(USER_NOT_FOUND);
        LocalDateTime until = suspensionEnd(action, now);
        LocalDateTime current = user.getSuspendedUntil();
        if (current != null && current.isAfter(until)) return;
        users.suspendUntil(c, userId, until);
    }

    /** Removes a review: it leaves the profile and the rating, and the reviewer is told the reason (section 13). */
    public void removeReview(int adminId, int reviewId, String reason) {
        new ReviewService(db).deleteByAdmin(adminId, reviewId, reason);
    }
}
