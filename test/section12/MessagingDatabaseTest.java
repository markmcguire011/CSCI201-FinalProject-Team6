package section12;

import edu.usc.marketplace.dao.MessageDAO;
import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.exception.ForbiddenException;
import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.InboxEntry;
import edu.usc.marketplace.model.Message;
import java.util.List;
import listingsupport.ListingDatabaseFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import static edu.usc.marketplace.model.ListingStatus.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "MARKETPLACE_TEST_MYSQL_PORT", matches = "[0-9]+")
class MessagingDatabaseTest extends ListingDatabaseFixture {
    private static final int OTHER = 3;

    @Test void sendChecksLengthMembershipAndListingStatus() throws Exception {
        int id = listing("Lamp", 10, AVAILABLE);
        int conv = messaging.openConversation(buyer, id);
        assertThrows(ValidationException.class, () -> messaging.send(buyer, conv, "   \n "));
        assertThrows(ValidationException.class, () -> messaging.send(buyer, conv, "a".repeat(1001)));
        assertEquals(1000, messaging.send(buyer, conv, "😀".repeat(1000)).getBody().codePointCount(0, 2000));
        assertEquals("Hi", messaging.send(seller.getId(), conv, "  Hi \n").getBody());
        assertThrows(NotFoundException.class, () -> messaging.send(OTHER, conv, "Me too"));
        assertThrows(NotFoundException.class, () -> messaging.history(OTHER, conv, null));
        assertEquals(1, count("SELECT COUNT(*) FROM conversations WHERE last_message_at IS NOT NULL"));

        for (var off : List.of(SOLD, INACTIVE, EXPIRED)) {
            execute("UPDATE listings SET status=? WHERE listing_id=?", off.name(), id);
            assertThrows(ConflictException.class, () -> messaging.send(buyer, conv, "Still there?"));
            assertFalse(messaging.conversation(buyer, conv).canMessage());
        }
        execute("UPDATE listings SET status='PENDING' WHERE listing_id=?", id);
        messaging.send(buyer, conv, "Pending is fine");
        listings.deleteByAdmin(id);
        assertThrows(NotFoundException.class, () -> messaging.send(buyer, conv, "Removed"));
        assertFalse(messaging.conversation(seller.getId(), conv).canMessage());
        assertEquals(3, count("SELECT COUNT(*) FROM messages"));
        assertThrows(ForbiddenException.class, () -> messaging.openConversation(seller.getId(), listing("Own", 5, AVAILABLE)));
    }

    @Test void inboxIsNewestFirstWithUnreadDotsAndCountsConversations() throws Exception {
        int lamp = messaging.openConversation(buyer, listing("Lamp", 10, AVAILABLE));
        int desk = messaging.openConversation(buyer, listing("Desk", 20, AVAILABLE));
        messaging.openConversation(OTHER, listing("Chair", 30, AVAILABLE));   // no messages: not in the inbox yet
        messaging.send(buyer, lamp, "Lamp 1");
        messaging.send(buyer, lamp, "Lamp 2");
        messaging.send(buyer, desk, "Desk 1");

        List<InboxEntry> inbox = messaging.inbox(seller.getId());
        assertEquals(List.of(desk, lamp), inbox.stream().map(InboxEntry::conversationId).toList());
        assertEquals("Taylor Lee", inbox.get(0).otherName());
        assertEquals("Lamp 2", inbox.get(1).lastMessage());
        assertTrue(inbox.get(0).unread() && inbox.get(1).unread());
        assertEquals(2, messaging.unreadCount(seller.getId()));   // 3 messages, 2 conversations
        assertEquals(0, messaging.unreadCount(buyer));
        assertEquals("Sam Park", messaging.inbox(buyer).get(0).otherName());

        messaging.markRead(seller.getId(), lamp);
        assertEquals(1, messaging.unreadCount(seller.getId()));
        messaging.send(seller.getId(), lamp, "Reply");
        assertEquals(List.of(lamp, desk), messaging.inbox(buyer).stream().map(InboxEntry::conversationId).toList());
        assertTrue(messaging.inbox(buyer).get(0).unread());
        assertThrows(NotFoundException.class, () -> messaging.markRead(OTHER, lamp));
    }

    @Test void historyLoadsFiftyAtATimeOldestFirst() throws Exception {
        int conv = messaging.openConversation(buyer, listing("Lamp", 10, AVAILABLE));
        execute("UPDATE conversations SET last_message_at=NOW()");
        for (int i = 1; i <= 120; i++) {
            execute("INSERT INTO messages(conversation_id,sender_id,body,sent_at) VALUES(?,?,?,'2026-01-01 12:00:00')",
                    conv, buyer, "m" + i);   // same second: the id breaks the tie
        }
        List<Message> newest = messaging.history(buyer, conv, null);
        assertEquals(MessageDAO.PAGE_SIZE, newest.size());
        assertEquals("m71", newest.get(0).getBody());
        assertEquals("m120", newest.get(49).getBody());
        List<Message> older = messaging.history(buyer, conv, newest.get(0).getId());
        assertEquals("m21", older.get(0).getBody());
        assertEquals("m70", older.get(49).getBody());
        assertEquals(20, messaging.history(buyer, conv, older.get(0).getId()).size());
    }
}
