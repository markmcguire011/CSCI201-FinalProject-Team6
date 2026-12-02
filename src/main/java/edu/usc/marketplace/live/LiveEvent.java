package edu.usc.marketplace.live;

import edu.usc.marketplace.servlet.BaseServlet;

/**
 * One message on the live connection (section 14), sent as JSON, for example
 * {"type": "listing.status", "data": {"id": 42, "status": "SOLD"}}.
 *
 * Types: listing.created, listing.updated, listing.status (every open tab), message.new, message.read and
 * notification.new (only the user's own tabs), rating.updated (every open tab).
 */
public record LiveEvent(String type, Object data) {

    public String toJson() {
        return BaseServlet.GSON.toJson(this);
    }
}
