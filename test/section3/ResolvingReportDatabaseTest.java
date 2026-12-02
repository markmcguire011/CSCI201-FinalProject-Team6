package section3;

import edu.usc.marketplace.dao.SearchQuery;
import edu.usc.marketplace.dao.UserDAO;
import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.Listing;
import edu.usc.marketplace.model.Report;
import edu.usc.marketplace.model.ReportAction;
import edu.usc.marketplace.service.AdminService;
import edu.usc.marketplace.service.SavedListingService;
import listingsupport.ListingDatabaseFixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static edu.usc.marketplace.model.ListingStatus.AVAILABLE;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Section 3, Resolving a report, against MySQL (Testing Plan 3f-W1, 3f-W2, 3f-B1 to 3f-B5).
 * Users from the fixture: 1 Sam Park (seller), 2 Taylor Lee, 3 Alex Kim. This test adds two administrators, 4 and 5.
 */
@EnabledIfEnvironmentVariable(named = "MARKETPLACE_TEST_MYSQL_PORT", matches = "[0-9]+")
class ResolvingReportDatabaseTest extends ListingDatabaseFixture {
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 8, 12, 0);
    private static final int SELLER = 1, REPORTER = 2, OTHER = 3, ADMIN = 4, SECOND_ADMIN = 5;

    private AdminService admin;
    private UserDAO users;

    @BeforeEach
    void administrators() throws Exception {
        execute("INSERT INTO users(user_id,full_name,email,password_hash,account_type,verified,role) VALUES "
                + "(4,'Ada Admin','ada@usc.edu','fixture','ALUMNI',TRUE,'ADMIN'),"
                + "(5,'Bo Admin','bo@usc.edu','fixture','ALUMNI',TRUE,'ADMIN')");
        admin = new AdminService(db);
        users = new UserDAO(db);
    }

    private int report(int reporter, String targetType, int targetId, String reason) throws Exception {
        execute("INSERT INTO reports(reporter_id,target_type,target_id,reason) VALUES(?,?,?,?)", reporter, targetType, targetId, reason);
        return (int) count("SELECT MAX(report_id) FROM reports");
    }

    private void assertResolved(Report r, int by, ReportAction action) {
        assertEquals("RESOLVED", r.getStatus());
        assertEquals(by, r.getHandledBy());
        assertEquals(action.name(), r.getActionTaken());
        assertNotNull(r.getResolvedAt());
    }

    // ----- 3f-W1: every branch changes only its own column -----

    @Test void hideChangesOnlyTheListing() throws Exception {
        int listing = listing("Fake tickets", 50, AVAILABLE);
        int id = report(REPORTER, "LISTING", listing, "SCAM");

        assertResolved(admin.resolveReport(ADMIN, id, ReportAction.HIDE_LISTING, NOW), ADMIN, ReportAction.HIDE_LISTING);

        assertTrue(listings.findById(listing).isDeletedByAdmin());
        assertEquals(AVAILABLE, listings.findById(listing).getStatus());
        assertNull(users.findById(SELLER).getSuspendedUntil());
    }

    @Test void suspendSevenDaysChangesOnlyTheUser() throws Exception {
        int listing = listing("Desk", 20, AVAILABLE);
        int id = report(REPORTER, "USER", OTHER, "OFFENSIVE");

        assertResolved(admin.resolveReport(ADMIN, id, ReportAction.SUSPEND_7_DAYS, NOW), ADMIN, ReportAction.SUSPEND_7_DAYS);

        assertEquals(LocalDateTime.of(2026, 11, 15, 12, 0), users.findById(OTHER).getSuspendedUntil());
        assertNull(users.findById(SELLER).getSuspendedUntil());
        assertFalse(listings.findById(listing).isDeletedByAdmin());
    }

    @Test void suspendPermanentlyOnAListingReportSuspendsItsSeller() throws Exception {
        int listing = listing("Desk", 20, AVAILABLE);
        int id = report(REPORTER, "LISTING", listing, "PROHIBITED_ITEM");

        assertResolved(admin.resolveReport(ADMIN, id, ReportAction.SUSPEND_PERMANENT, NOW), ADMIN, ReportAction.SUSPEND_PERMANENT);

        assertEquals(AdminService.PERMANENT, users.findById(SELLER).getSuspendedUntil());
        assertFalse(listings.findById(listing).isDeletedByAdmin());   // suspending does not hide the listing
    }

    @Test void dismissChangesNothingButTheReport() throws Exception {
        int listing = listing("Desk", 20, AVAILABLE);
        int id = report(REPORTER, "LISTING", listing, "OTHER");

        assertResolved(admin.resolveReport(ADMIN, id, ReportAction.DISMISS, NOW), ADMIN, ReportAction.DISMISS);

        assertFalse(listings.findById(listing).isDeletedByAdmin());
        assertNull(users.findById(SELLER).getSuspendedUntil());
        assertEquals(0, count("SELECT COUNT(*) FROM notifications"));
    }

    // ----- 3f-W2: one transaction -----

    @Test void aFailureAfterHidingUndoesTheHide() throws Exception {
        int listing = listing("Fake tickets", 50, AVAILABLE);
        int id = report(REPORTER, "LISTING", listing, "SCAM");

        // Administrator 99 does not exist, so saving handled_by fails after the listing was hidden.
        assertThrows(RuntimeException.class, () -> admin.resolveReport(99, id, ReportAction.HIDE_LISTING, NOW));

        assertFalse(listings.findById(listing).isDeletedByAdmin());
        assertEquals(1, count("SELECT COUNT(*) FROM reports WHERE report_id=" + id + " AND status='OPEN' AND handled_by IS NULL"));
        assertEquals(0, count("SELECT COUNT(*) FROM notifications"));
    }

    // ----- 3f-B1: a hidden listing is gone everywhere and the seller is told why -----

    @Test void aHiddenListingLeavesTheFeedSearchProfileAndSavedLists() throws Exception {
        int hidden = listing("Fake tickets", 50, AVAILABLE);
        int kept = listing("Real tickets", 60, AVAILABLE);
        new SavedListingService(db).save(OTHER, hidden);
        int id = report(REPORTER, "LISTING", hidden, "SCAM");

        admin.resolveReport(ADMIN, id, ReportAction.HIDE_LISTING, NOW);

        List<Integer> feed = listings.search(new SearchQuery()).stream().map(Listing::getId).toList();
        assertEquals(List.of(kept), feed);
        assertTrue(listings.search(new SearchQuery().keyword("Fake")).isEmpty());
        assertEquals(List.of(kept), listings.findBySeller(SELLER, true).stream().map(Listing::getId).toList());
        // It stays on the Saved page, marked "No longer available" (section 10).
        List<Listing> savedPage = new SavedListingService(db).savedPage(OTHER);
        assertEquals(1, savedPage.size());
        assertFalse(SavedListingService.isAvailable(savedPage.get(0)));

        assertEquals(1, count("SELECT COUNT(*) FROM notifications WHERE user_id=1 AND type='LISTING_REMOVED' AND listing_id=" + hidden
                + " AND text='Your listing \"Fake tickets\" was removed by an administrator. Reason: Scam.'"));
        // The live listing.status event is written in the same transaction.
        assertEquals(1, count("SELECT COUNT(*) FROM listing_events WHERE listing_id=" + hidden + " AND event_type='ListingStatusChanged'"));
    }

    @Test void aSecondReportAboutAHiddenListingDoesNotNotifyTheSellerAgain() throws Exception {
        int listing = listing("Fake tickets", 50, AVAILABLE);
        int first = report(REPORTER, "LISTING", listing, "SCAM");
        int second = report(OTHER, "LISTING", listing, "OFFENSIVE");

        admin.resolveReport(ADMIN, first, ReportAction.HIDE_LISTING, NOW);
        assertResolved(admin.resolveReport(SECOND_ADMIN, second, ReportAction.HIDE_LISTING, NOW), SECOND_ADMIN, ReportAction.HIDE_LISTING);

        assertEquals(1, count("SELECT COUNT(*) FROM notifications WHERE type='LISTING_REMOVED'"));
        assertEquals(1, count("SELECT COUNT(*) FROM listing_events WHERE listing_id=" + listing));
    }

    // ----- suspensions -----

    @Test void aSevenDaySuspensionDoesNotShortenAPermanentOne() throws Exception {
        int first = report(REPORTER, "USER", OTHER, "SCAM");
        int second = report(SELLER, "USER", OTHER, "OFFENSIVE");

        admin.resolveReport(ADMIN, first, ReportAction.SUSPEND_PERMANENT, NOW);
        assertResolved(admin.resolveReport(ADMIN, second, ReportAction.SUSPEND_7_DAYS, NOW), ADMIN, ReportAction.SUSPEND_7_DAYS);

        assertEquals(AdminService.PERMANENT, users.findById(OTHER).getSuspendedUntil());
    }

    @Test void aLongerSuspensionReplacesAShorterOne() throws Exception {
        int first = report(REPORTER, "USER", OTHER, "SCAM");
        int second = report(SELLER, "USER", OTHER, "OFFENSIVE");

        admin.resolveReport(ADMIN, first, ReportAction.SUSPEND_7_DAYS, NOW);
        admin.resolveReport(ADMIN, second, ReportAction.SUSPEND_PERMANENT, NOW);

        assertEquals(AdminService.PERMANENT, users.findById(OTHER).getSuspendedUntil());
    }

    @Test void anAdministratorCannotSuspendTheirOwnAccount() throws Exception {
        int id = report(REPORTER, "USER", ADMIN, "OTHER");

        ValidationException e = assertThrows(ValidationException.class,
                () -> admin.resolveReport(ADMIN, id, ReportAction.SUSPEND_PERMANENT, NOW));
        assertEquals("You can't suspend your own account.", e.getMessage());
        assertNull(users.findById(ADMIN).getSuspendedUntil());
        assertEquals(1, count("SELECT COUNT(*) FROM reports WHERE status='OPEN'"));
        // Another administrator can.
        assertResolved(admin.resolveReport(SECOND_ADMIN, id, ReportAction.SUSPEND_7_DAYS, NOW), SECOND_ADMIN, ReportAction.SUSPEND_7_DAYS);
    }

    // ----- refusals -----

    @Test void hideIsRefusedOnAReportAboutAUser() throws Exception {
        int id = report(REPORTER, "USER", OTHER, "SCAM");

        ValidationException e = assertThrows(ValidationException.class,
                () -> admin.resolveReport(ADMIN, id, ReportAction.HIDE_LISTING, NOW));
        assertEquals("Only a reported listing can be hidden.", e.getMessage());
        assertEquals(1, count("SELECT COUNT(*) FROM reports WHERE status='OPEN'"));
    }

    @Test void aMissingReportOrActionIsRefused() throws Exception {
        int id = report(REPORTER, "USER", OTHER, "SCAM");

        assertThrows(NotFoundException.class, () -> admin.resolveReport(ADMIN, 9999, ReportAction.DISMISS, NOW));
        assertThrows(ValidationException.class, () -> admin.resolveReport(ADMIN, id, null, NOW));
        assertEquals(1, count("SELECT COUNT(*) FROM reports WHERE status='OPEN'"));
    }

    @Test void aResolvedReportCannotBeResolvedAgain() throws Exception {
        int id = report(REPORTER, "USER", OTHER, "SCAM");
        admin.resolveReport(ADMIN, id, ReportAction.DISMISS, NOW);

        ConflictException e = assertThrows(ConflictException.class,
                () -> admin.resolveReport(SECOND_ADMIN, id, ReportAction.SUSPEND_PERMANENT, NOW));
        assertEquals("Another administrator already handled this report", e.getMessage());
        assertNull(users.findById(OTHER).getSuspendedUntil());
    }

    // ----- 3f-B5: two administrators at the same moment -----

    @Test void twoAdministratorsAtOnceOnlyOneActionIsSaved() throws Exception {
        for (int round = 0; round < 10; round++) {
            int listing = listing("Fake tickets " + round, 50, AVAILABLE);
            int id = report(REPORTER, "LISTING", listing, "SCAM");
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Callable<String> hide = () -> attempt(start, ADMIN, id, ReportAction.HIDE_LISTING);
                Callable<String> dismiss = () -> attempt(start, SECOND_ADMIN, id, ReportAction.DISMISS);
                Future<String> a = pool.submit(hide), b = pool.submit(dismiss);
                start.countDown();
                List<String> results = List.of(a.get(), b.get());

                assertEquals(1, results.stream().filter("saved"::equals).count(), results.toString());
                assertEquals(1, results.stream().filter("Another administrator already handled this report"::equals).count(),
                        results.toString());
                // What is saved matches the administrator who won.
                boolean hidden = listings.findById(listing).isDeletedByAdmin();
                assertEquals(hidden ? 1 : 0, count("SELECT COUNT(*) FROM reports WHERE report_id=" + id
                        + " AND action_taken='HIDE_LISTING' AND handled_by=" + ADMIN));
                assertEquals(hidden ? 0 : 1, count("SELECT COUNT(*) FROM reports WHERE report_id=" + id
                        + " AND action_taken='DISMISS' AND handled_by=" + SECOND_ADMIN));
            } finally {
                pool.shutdownNow();
            }
        }
    }

    private String attempt(CountDownLatch start, int adminId, int reportId, ReportAction action) throws InterruptedException {
        start.await();
        try {
            admin.resolveReport(adminId, reportId, action, NOW);
            return "saved";
        } catch (ConflictException e) {
            return e.getMessage();
        }
    }
}
