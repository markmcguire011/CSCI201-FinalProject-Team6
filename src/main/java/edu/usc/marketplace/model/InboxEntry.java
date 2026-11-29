package edu.usc.marketplace.model;

import java.time.LocalDateTime;

/**
 * One row of the Messages inbox, as seen by one user. Also the header of an open conversation.
 *
 * @param listingPhotoUrl "photos/{file name}" of the listing's first photo, or null
 * @param lastMessage     null for a conversation with no messages yet
 * @param unread          the other person sent something this user has not read
 * @param canMessage      the listing is Available or Pending and was not removed by an administrator
 */
public record InboxEntry(int conversationId, int listingId, String listingTitle, String listingPhotoUrl,
                         int otherUserId, String otherName, String lastMessage, LocalDateTime lastMessageAt,
                         boolean unread, boolean canMessage) {
}
