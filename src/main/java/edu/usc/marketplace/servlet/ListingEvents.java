package edu.usc.marketplace.servlet;

import jakarta.servlet.http.HttpSession;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerEndpoint;
import jakarta.websocket.server.ServerEndpointConfig;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The page's live connection. Listing invalidations go to everyone; subscribers reload through the normal
 * authorized HTTP endpoints. A logged-in page also receives its own unread notification count.
 */
@ServerEndpoint(value = "/live", configurator = ListingEvents.WhoIsConnecting.class)
public class ListingEvents {
    private static final String USER = "userId";
    private static final Set<Session> clients = ConcurrentHashMap.newKeySet();
    private static final Map<Integer, Set<Session>> byUser = new ConcurrentHashMap<>();

    /**
     * Remembers which logged-in user opened the connection, read from their HTTP session during the handshake.
     * Tomcat passes a per-connection copy of the config here, so each connection keeps its own user.
     */
    public static class WhoIsConnecting extends ServerEndpointConfig.Configurator {
        @Override
        public void modifyHandshake(ServerEndpointConfig config, HandshakeRequest request, HandshakeResponse response) {
            Object user = request.getHttpSession() instanceof HttpSession s ? s.getAttribute(BaseServlet.SESSION_USER_ID) : null;
            if (user instanceof Integer id) config.getUserProperties().put(USER, id);
        }
    }

    @OnOpen public void open(Session client) {
        clients.add(client);
        if (client.getUserProperties().get(USER) instanceof Integer id) {
            // Inside compute, so a close emptying the same set cannot drop this session.
            byUser.compute(id, (k, sessions) -> {
                Set<Session> all = sessions == null ? ConcurrentHashMap.newKeySet() : sessions;
                all.add(client);
                return all;
            });
        }
    }

    @OnClose public void close(Session client) {
        clients.remove(client);
        if (client.getUserProperties().get(USER) instanceof Integer id) {
            byUser.computeIfPresent(id, (k, sessions) -> {
                sessions.remove(client);
                return sessions.isEmpty() ? null : sessions;
            });
        }
    }

    public static void publish(String type, long eventId, int listingId, int version) {
        String event = "{\"type\":\"" + type + "\",\"data\":{\"eventId\":" + eventId
                + ",\"id\":" + listingId + ",\"version\":" + version + "}}";
        for (Session client : clients) {
            if (client.isOpen()) client.getAsyncRemote().sendText(event);
        }
    }

    /** A user's rating changed (review posted or removed). Ratings are public, so every open page hears it and reloads. */
    public static void publishRating(int userId) {
        String event = "{\"type\":\"rating.updated\",\"data\":{\"userId\":" + userId + "}}";
        for (Session client : clients) {
            if (client.isOpen()) client.getAsyncRemote().sendText(event);
        }
    }

    public static boolean isConnected(int userId) {
        return byUser.containsKey(userId);
    }

    /** The bell's new count, to every page this user has open. */
    public static void sendUnread(int userId, int count) {
        String event = "{\"type\":\"notification.unread\",\"data\":{\"count\":" + count + "}}";
        for (Session client : byUser.getOrDefault(userId, Set.of())) {
            if (client.isOpen()) client.getAsyncRemote().sendText(event);
        }
    }
}
