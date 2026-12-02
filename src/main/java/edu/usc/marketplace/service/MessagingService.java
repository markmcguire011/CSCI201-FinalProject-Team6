package edu.usc.marketplace.service;

import edu.usc.marketplace.dao.ConversationDAO;
import edu.usc.marketplace.dao.Database;
import edu.usc.marketplace.dao.ListingDAO;
import edu.usc.marketplace.dao.MessageDAO;
import edu.usc.marketplace.exception.ConflictException;
import edu.usc.marketplace.exception.ForbiddenException;
import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.Conversation;
import edu.usc.marketplace.model.InboxEntry;
import edu.usc.marketplace.model.Listing;
import edu.usc.marketplace.model.Message;
import edu.usc.marketplace.live.BroadcastService;
import edu.usc.marketplace.live.LiveEvent;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * Messaging (section 12). AuthFilter has already checked that the user is logged in, verified and not suspended.
 *
 * Every method that reads or writes a conversation first checks that the user is its buyer or seller; anyone else
 * gets "Conversation not found." so they cannot tell which conversations exist.
 */
public class MessagingService {
    public static final int MAX_LENGTH = 1000;
    public static final String TURNED_OFF = "Messaging is turned off for this listing.";
    public static final String NOT_FOUND = "Conversation not found.";
    public static final String EMPTY = "Type a message first.";
    public static final String TOO_LONG = "Messages can be up to 1,000 characters.";

    private final Database db;
    private final ListingDAO listings;
    private final ConversationDAO conversations;
    private final MessageDAO messages;

    public MessagingService() {
        this(Database.get());
    }

    public MessagingService(Database db) {
        this.db = db;
        listings = new ListingDAO(db);
        conversations = new ConversationDAO(db);
        messages = new MessageDAO(db);
    }

    /** Message Seller: the buyer's conversation about the listing, created the first time. Returns its id. */
    public int openConversation(int buyerId, int listingId) {
        return db.inTransaction(c -> {
            Listing l = lockOpenListing(c, listingId);
            if (l.getSellerId() == buyerId) throw new ForbiddenException("You can't message yourself about your own listing.");
            return conversations.findOrCreate(c, listingId, buyerId, l.getSellerId());
        });
    }

    /**
     * Saves the message and moves the conversation to the top of both inboxes in one transaction, then hands it to
     * the background worker that pushes it to both people over the WebSocket.
     * The listing row is locked so a status change cannot slip in between the check and the insert.
     */
    public Message send(int senderId, int conversationId, String body) {
        String text = body == null ? "" : body.strip();
        int length = text.codePointCount(0, text.length());   // what MySQL counts, so an emoji is 1 character
        if (length == 0) throw new ValidationException(EMPTY, Map.of("body", EMPTY));
        if (length > MAX_LENGTH) throw new ValidationException(TOO_LONG, Map.of("body", TOO_LONG));

        Conversation[] conversation = new Conversation[1];
        Message saved = db.inTransaction(c -> {
            conversation[0] = participantOf(conversations.findById(c, conversationId), senderId);
            lockOpenListing(c, conversation[0].getListingId());
            Message m = messages.insert(c, conversationId, senderId, text);
            conversations.touch(c, conversationId);
            return m;
        });
        // message.new to the recipient, and to the sender's other tabs; each with their own unread count.
        for (int user : List.of(conversation[0].getBuyerId(), conversation[0].getSellerId())) {
            BroadcastService.sendToUser(user, () -> new LiveEvent("message.new",
                    Map.of("message", saved, "unreadConversations", messages.unreadCount(user))));
        }
        return saved;
    }

    public List<InboxEntry> inbox(int userId) {
        return conversations.inboxFor(userId);
    }

    /** The header of an open conversation: listing, the other person, and whether messaging is still on. */
    public InboxEntry conversation(int userId, int conversationId) {
        InboxEntry entry = conversations.entryFor(conversationId, userId);
        if (entry == null) throw new NotFoundException(NOT_FOUND);
        return entry;
    }

    /** 50 messages, oldest first: the newest ones, or the 50 before beforeId. */
    public List<Message> history(int userId, int conversationId, Integer beforeId) {
        participantOf(conversations.findById(conversationId), userId);
        return messages.page(conversationId, beforeId);
    }

    /** Marks the other person's messages read, and updates the unread count in the user's other tabs. */
    public void markRead(int userId, int conversationId) {
        participantOf(conversations.findById(conversationId), userId);
        if (messages.markRead(conversationId, userId) > 0) {
            BroadcastService.sendToUser(userId, () -> new LiveEvent("message.read",
                    Map.of("conversationId", conversationId, "unreadConversations", messages.unreadCount(userId))));
        }
    }

    public int unreadCount(int userId) {
        return messages.unreadCount(userId);
    }

    private static Conversation participantOf(Conversation c, int userId) {
        if (c == null || !c.includes(userId)) throw new NotFoundException(NOT_FOUND);
        return c;
    }

    private Listing lockOpenListing(Connection c, int listingId) throws SQLException {
        Listing l = listings.findForUpdate(c, listingId);
        if (l == null || l.isDeletedByAdmin()) throw new NotFoundException("Listing not found.");
        if (!l.getStatus().canMessage()) throw new ConflictException(TURNED_OFF);
        return l;
    }
}
