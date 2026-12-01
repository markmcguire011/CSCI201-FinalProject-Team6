package edu.usc.marketplace.dao;

import edu.usc.marketplace.model.Conversation;
import edu.usc.marketplace.model.InboxEntry;
import edu.usc.marketplace.model.ListingCard;
import edu.usc.marketplace.model.ListingStatus;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** Reads and writes the conversations table: one conversation per buyer per listing. */
public class ConversationDAO extends BaseDAO<Conversation> {
    private static final String SELECT = "SELECT c.*, u.full_name AS buyer_name FROM conversations c "
            + "JOIN users u ON u.user_id = c.buyer_id ";

    /**
     * Inbox rows as seen by the viewer, whose id is the single ? in the derived table v.
     * The last message is the newest by (sent_at, message_id), which the (conversation_id, sent_at) index serves.
     */
    private static final String INBOX = "SELECT c.conversation_id, c.listing_id, l.title, l.status, l.deleted_by_admin, "
            + "(SELECT p.file_path FROM listing_photos p WHERE p.listing_id = l.listing_id ORDER BY p.sort_order LIMIT 1) AS cover, "
            + "u.user_id AS other_id, u.full_name AS other_name, lm.body AS last_body, lm.sent_at AS last_sent_at, "
            + "EXISTS (SELECT 1 FROM messages m WHERE m.conversation_id = c.conversation_id "
            + "        AND m.sender_id <> v.id AND m.is_read = FALSE) AS unread "
            + "FROM (SELECT ? AS id) v "
            + "JOIN conversations c ON v.id IN (c.buyer_id, c.seller_id) "
            + "JOIN listings l ON l.listing_id = c.listing_id "
            + "JOIN users u ON u.user_id = IF(c.buyer_id = v.id, c.seller_id, c.buyer_id) "
            + "LEFT JOIN messages lm ON lm.message_id = (SELECT m.message_id FROM messages m "
            + "        WHERE m.conversation_id = c.conversation_id ORDER BY m.sent_at DESC, m.message_id DESC LIMIT 1) ";

    public ConversationDAO(Database db) {
        super(db);
    }

    public ConversationDAO() {
        super();
    }

    @Override
    protected Conversation mapRow(ResultSet rs) throws SQLException {
        Conversation c = new Conversation();
        c.setId(rs.getInt("conversation_id"));
        c.setListingId(rs.getInt("listing_id"));
        c.setBuyerId(rs.getInt("buyer_id"));
        c.setSellerId(rs.getInt("seller_id"));
        c.setCreatedAt(time(rs, "created_at"));
        c.setLastMessageAt(time(rs, "last_message_at"));
        c.setBuyerName(rs.getString("buyer_name"));
        return c;
    }

    /**
     * The conversation between this buyer and the listing's seller, created the first time.
     * INSERT IGNORE plus the UNIQUE (listing_id, buyer_id) rule means two quick clicks still make one row.
     */
    public int findOrCreate(Connection c, int listingId, int buyerId, int sellerId) throws SQLException {
        update(c, "INSERT IGNORE INTO conversations (listing_id, buyer_id, seller_id) VALUES (?, ?, ?)", listingId, buyerId, sellerId);
        return (int) queryLong(c, "SELECT conversation_id FROM conversations WHERE listing_id = ? AND buyer_id = ?", listingId, buyerId);
    }

    public Conversation findById(int conversationId) {
        return queryOne(SELECT + "WHERE c.conversation_id = ?", conversationId);
    }

    public Conversation findById(Connection c, int conversationId) throws SQLException {
        return queryOne(c, SELECT + "WHERE c.conversation_id = ?", conversationId);
    }

    /** The inbox: every conversation the user is part of that has a message, newest message first. */
    public List<InboxEntry> inboxFor(int userId) {
        return entries(INBOX + "WHERE c.last_message_at IS NOT NULL ORDER BY lm.message_id DESC", userId);
    }

    /** One conversation as the viewer's inbox would show it, even before its first message. Null if the viewer is not in it. */
    public InboxEntry entryFor(int conversationId, int viewerId) {
        List<InboxEntry> rows = entries(INBOX + "WHERE c.conversation_id = ?", viewerId, conversationId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Buyers who sent the seller at least one message about the listing: the choices in the Mark as Sold dialog. */
    public List<Conversation> buyersWhoMessaged(Connection c, int listingId) throws SQLException {
        return queryList(c, SELECT + "WHERE c.listing_id = ? AND EXISTS (SELECT 1 FROM messages m "
                + "WHERE m.conversation_id = c.conversation_id AND m.sender_id = c.buyer_id) ORDER BY c.last_message_at DESC",
                listingId);
    }

    /** Called after a new message is saved, inside the same transaction. */
    public void touch(Connection c, int conversationId) throws SQLException {
        update(c, "UPDATE conversations SET last_message_at = NOW() WHERE conversation_id = ?", conversationId);
    }

    private List<InboxEntry> entries(String sql, Object... args) {
        try (Connection c = db.getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                List<InboxEntry> rows = new ArrayList<>();
                while (rs.next()) {
                    boolean open = !rs.getBoolean("deleted_by_admin") && ListingStatus.valueOf(rs.getString("status")).canMessage();
                    rows.add(new InboxEntry(rs.getInt("conversation_id"), rs.getInt("listing_id"), rs.getString("title"),
                            ListingCard.photoUrl(rs.getString("cover")), rs.getInt("other_id"), rs.getString("other_name"),
                            rs.getString("last_body"), time(rs, "last_sent_at"), rs.getBoolean("unread"), open));
                }
                return rows;
            }
        } catch (SQLException e) {
            throw new DataException(e);
        }
    }
}
