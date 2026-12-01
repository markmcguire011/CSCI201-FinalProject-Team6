package edu.usc.marketplace.model;

import java.time.LocalDateTime;

/** A row of the conversations table: one buyer talking to one seller about one listing. */
public class Conversation extends BaseEntity {
    private int listingId;
    private int buyerId;
    private int sellerId;
    private LocalDateTime lastMessageAt;
    private String buyerName;   // from users, for the Mark as Sold buyer choices

    public boolean includes(int userId) {
        return userId == buyerId || userId == sellerId;
    }

    public int getListingId() {
        return listingId;
    }

    public void setListingId(int listingId) {
        this.listingId = listingId;
    }

    public int getBuyerId() {
        return buyerId;
    }

    public void setBuyerId(int buyerId) {
        this.buyerId = buyerId;
    }

    public int getSellerId() {
        return sellerId;
    }

    public void setSellerId(int sellerId) {
        this.sellerId = sellerId;
    }

    public LocalDateTime getLastMessageAt() {
        return lastMessageAt;
    }

    public void setLastMessageAt(LocalDateTime lastMessageAt) {
        this.lastMessageAt = lastMessageAt;
    }

    public String getBuyerName() {
        return buyerName;
    }

    public void setBuyerName(String buyerName) {
        this.buyerName = buyerName;
    }
}
