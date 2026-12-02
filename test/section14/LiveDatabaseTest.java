package section14;

import edu.usc.marketplace.dao.ListingActions;
import edu.usc.marketplace.dao.ListingDAO;
import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.live.ExpiryJob;
import listingsupport.ListingDatabaseFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static edu.usc.marketplace.model.ListingStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 14 against MySQL: version-checked status changes and the daily expiry. */
@EnabledIfEnvironmentVariable(named = "MARKETPLACE_TEST_MYSQL_PORT", matches = "[0-9]+")
class LiveDatabaseTest extends ListingDatabaseFixture {

    @Test void aStatusChangeFromAnOldVersionIsRefusedWithTheRefreshMessage() throws Exception {
        int id = listing("Desk", 50, AVAILABLE);
        actions.change(seller, id, PENDING, 1, null, null);
        ConflictException e = assertThrows(ConflictException.class, () -> actions.change(seller, id, INACTIVE, 1, null, null));
        assertEquals("This listing was just changed. Refresh and try again.", e.getMessage());
        assertEquals(PENDING, listings.findById(id).getStatus());
        assertEquals(2, listings.findById(id).getVersion());
    }

    @Test void changeStatusChangesNothingWhenTheVersionMoved() throws Exception {
        int id = listing("Desk", 50, AVAILABLE);
        assertFalse((boolean) db.inTransaction(c -> listings.changeStatus(c, id, SOLD, 7)));
        assertTrue((boolean) db.inTransaction(c -> listings.changeStatus(c, id, INACTIVE, 1)));
        assertEquals(INACTIVE, listings.findById(id).getStatus());
        assertEquals(2, listings.findById(id).getVersion());
    }

    @Test void expireUsesTheVersionSoAnEditInBetweenWins() throws Exception {
        int id = listing("Old lamp", 5, AVAILABLE);
        execute("UPDATE listings SET last_activity_at = NOW() - INTERVAL 61 DAY WHERE listing_id = ?", id);
        assertEquals(java.util.List.of(id), db.inTransaction(c -> listings.findStale(c, ListingDAO.STALE_DAYS, 0, 10)));
        assertFalse((boolean) db.inTransaction(c -> listings.expire(c, id, 99, ListingDAO.STALE_DAYS)));
        assertEquals(AVAILABLE, listings.findById(id).getStatus());
    }

    @Test void theDailyJobExpiresNotifiesAndQueuesTheLiveEvent() throws Exception {
        int stale = listing("Old lamp", 5, AVAILABLE);
        int fresh = listing("New lamp", 5, AVAILABLE);
        execute("UPDATE listings SET last_activity_at = NOW() - INTERVAL 61 DAY WHERE listing_id = ?", stale);
        ListingActions jobActions = actions;
        new ExpiryJob(() -> jobActions).run();
        assertEquals(EXPIRED, listings.findById(stale).getStatus());
        assertEquals(AVAILABLE, listings.findById(fresh).getStatus());
        assertEquals(1, count("SELECT COUNT(*) FROM notifications WHERE type='LISTING_EXPIRED' AND user_id=1 "
                + "AND text LIKE '%expired after 60 days without activity.'"));
        // listing.status goes out from this row after the commit
        assertEquals(1, count("SELECT COUNT(*) FROM listing_events WHERE listing_id=" + stale
                + " AND event_type='ListingStatusChanged' AND version=2"));
    }
}
