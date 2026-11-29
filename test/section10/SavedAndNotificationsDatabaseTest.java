package section10;

import edu.usc.marketplace.dao.ListingDAO;
import edu.usc.marketplace.dao.NotificationDAO;
import edu.usc.marketplace.dao.PhotoDAO;
import edu.usc.marketplace.model.Listing;
import edu.usc.marketplace.model.ListingForm;
import edu.usc.marketplace.model.Notification;
import edu.usc.marketplace.service.ListingService;
import edu.usc.marketplace.service.NotificationService;
import edu.usc.marketplace.service.SavedListingService;
import edu.usc.marketplace.storage.FileStorageService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import listingsupport.ListingDatabaseFixture;
import edu.usc.marketplace.model.UploadedFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static edu.usc.marketplace.model.ListingStatus.*;
import static org.junit.jupiter.api.Assertions.*;

/** Section 10: the Saved page and the notifications savers get when a listing drops in price or sells. */
@EnabledIfEnvironmentVariable(named = "MARKETPLACE_TEST_MYSQL_PORT", matches = "[0-9]+")
class SavedAndNotificationsDatabaseTest extends ListingDatabaseFixture {
    private static final int OTHER = 3;

    private ListingService editor() throws Exception {
        return new ListingService(new ListingDAO(db), new PhotoDAO(db), new FileStorageService(uploads), db::inTransaction,
                new NotificationService(db));
    }

    private ListingForm edit(int price, int version) {
        ListingForm form = new ListingForm();
        form.title = "Desk";
        form.category = "Furniture";
        form.price = String.valueOf(price);
        form.condition = "Good";
        form.pickupSpot = "Library";
        form.description = "Sturdy";
        form.version = version;
        form.keepPhotoIds = new ArrayList<>();
        return form;
    }

    private List<String> texts(int user) {
        return new NotificationDAO(db).recent(user).stream().map(n -> n.getType() + ": " + n.getText()).toList();
    }

    @Test void priceDropNotifiesEverySaverOnceAndAnIncreaseNotifiesNobody() throws Exception {
        int id = listing("Desk", 50, AVAILABLE);
        saved.save(buyer, id);
        saved.save(OTHER, id);
        editor().update(seller, id, edit(60, 1));
        assertEquals(0, count("SELECT COUNT(*) FROM notifications"));
        editor().update(seller, id, edit(40, 2));
        assertEquals(List.of("PRICE_DROP: Price drop: \"Desk\" is now $40 (was $60)."), texts(buyer));
        assertEquals(1, texts(OTHER).size());
        assertEquals(0, texts(seller.getId()).size());
        assertEquals(id, count("SELECT listing_id FROM notifications WHERE user_id=2"));
        assertEquals("index.html?listing=" + id, new NotificationDAO(db).recent(buyer).get(0).getLink());
    }

    @Test void markingSoldNotifiesSaversAndOtherStatusChangesDoNot() throws Exception {
        int id = listing("Lamp", 20, AVAILABLE);
        saved.save(OTHER, id);
        actions.change(seller, id, PENDING, 1, null, null);
        assertEquals(0, count("SELECT COUNT(*) FROM notifications"));
        int conversation = messaging.openConversation(buyer, id);
        execute("INSERT INTO messages(conversation_id,sender_id,body) VALUES(?,?,?)", conversation, buyer, "Interested");
        actions.change(seller, id, SOLD, 2, buyer, new UploadedFile("r.pdf", "%PDF-1.4\nx".getBytes(StandardCharsets.US_ASCII)));
        assertEquals(List.of("SOLD: \"Lamp\", which you saved, was marked Sold."), texts(OTHER));
        // The buyer did not save it: only the review request.
        assertEquals(List.of("REVIEW_REQUEST"), new NotificationDAO(db).recent(buyer).stream().map(Notification::getType).toList());
    }

    @Test void savedPageKeepsUnavailableListingsNewestFirst() throws Exception {
        int sold = listing("Sold", 1, AVAILABLE);
        int inactive = listing("Inactive", 1, AVAILABLE);
        int removed = listing("Removed", 1, AVAILABLE);
        int open = listing("Open", 1, AVAILABLE);
        for (int id : List.of(sold, inactive, removed, open)) saved.save(buyer, id);
        execute("UPDATE saved_listings SET saved_at = NOW() - INTERVAL listing_id MINUTE");   // lower id = saved more recently
        execute("UPDATE listings SET status='SOLD' WHERE listing_id=?", sold);
        execute("UPDATE listings SET status='INACTIVE' WHERE listing_id=?", inactive);
        listings.deleteByAdmin(removed);

        List<Listing> page = saved.savedPage(buyer);
        assertEquals(List.of(sold, inactive, removed, open), page.stream().map(Listing::getId).toList());
        assertEquals(List.of(true, false, false, true), page.stream().map(SavedListingService::isAvailable).toList());
        assertTrue(saved.savedPage(OTHER).isEmpty());
    }

    @Test void bellShowsTheTwentyNewestAndOpeningItMarksThemRead() throws Exception {
        int id = listing("Desk", 50, AVAILABLE);
        saved.save(buyer, id);
        for (int price = 49; price >= 25; price--) {
            editor().update(seller, id, edit(price, 50 - price));
        }
        NotificationDAO bell = new NotificationDAO(db);
        assertEquals(25, bell.unreadCount(buyer));
        List<Notification> recent = bell.recent(buyer);
        assertEquals(20, recent.size());
        assertTrue(recent.get(0).getText().contains("now $25"));
        bell.markRead(buyer);
        assertEquals(0, bell.unreadCount(buyer));
        assertTrue(bell.recent(buyer).stream().allMatch(Notification::isRead));
    }
}
