package edu.usc.marketplace.dao;

import edu.usc.marketplace.model.Message;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;

/** Reads and writes the messages table. */
public class MessageDAO extends BaseDAO<Message> {
    public static final int PAGE_SIZE = 50;

    public MessageDAO(Database db) {
        super(db);
    }

    public MessageDAO() {
        super();
    }

    @Override
    protected Message mapRow(ResultSet rs) throws SQLException {
        Message m = new Message();
        m.setId(rs.getInt("message_id"));
        m.setConversationId(rs.getInt("conversation_id"));
        m.setSenderId(rs.getInt("sender_id"));
        m.setBody(rs.getString("body"));
        m.setSentAt(time(rs, "sent_at"));
        m.setCreatedAt(m.getSentAt());
        m.setRead(rs.getBoolean("is_read"));
        return m;
    }

    /** Saves a message inside the caller's transaction and returns it as stored. */
    public Message insert(Connection c, int conversationId, int senderId, String body) throws SQLException {
        int id = insert(c, "INSERT INTO messages (conversation_id, sender_id, body) VALUES (?, ?, ?)", conversationId, senderId, body);
        return queryOne(c, "SELECT * FROM messages WHERE message_id = ?", id);
    }

    /**
     * Up to 50 messages, oldest first: the newest ones, or with beforeId (the oldest message shown) the 50 before it.
     * Uses the (conversation_id, sent_at) index.
     */
    public List<Message> page(int conversationId, Integer beforeId) {
        List<Message> newestFirst = beforeId == null
                ? queryList("SELECT * FROM messages WHERE conversation_id = ? ORDER BY sent_at DESC, message_id DESC LIMIT ?",
                        conversationId, PAGE_SIZE)
                : queryList("SELECT * FROM messages WHERE conversation_id = ? AND (sent_at, message_id) < "
                        + "(SELECT sent_at, message_id FROM messages WHERE message_id = ?) ORDER BY sent_at DESC, message_id DESC LIMIT ?", conversationId, beforeId, PAGE_SIZE);
        Collections.reverse(newestFirst);
        return newestFirst;
    }

    /** Marks the other person's messages as read. Returns how many changed. */
    public int markRead(int conversationId, int readerId) {
        return update("UPDATE messages SET is_read = TRUE WHERE conversation_id = ? AND sender_id <> ? AND is_read = FALSE",
                conversationId, readerId);
    }

    /** How many of the user's conversations have a message they have not read: the number on the Messages tab. */
    public int unreadCount(int userId) {
        return (int) queryLong("SELECT COUNT(*) FROM conversations c WHERE ? IN (c.buyer_id, c.seller_id) AND EXISTS "
                + "(SELECT 1 FROM messages m WHERE m.conversation_id = c.conversation_id AND m.sender_id <> ? AND m.is_read = FALSE)",
                userId, userId);
    }
}
