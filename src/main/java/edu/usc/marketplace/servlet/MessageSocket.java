package edu.usc.marketplace.servlet;

import edu.usc.marketplace.dao.MessageDAO;
import edu.usc.marketplace.model.Conversation;
import edu.usc.marketplace.model.Message;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.CloseReason;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.OnClose;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerEndpoint;
import jakarta.websocket.server.ServerEndpointConfig;

import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * WebSocket /live/messages (section 12): pushes new messages and unread counts to the logged-in user's open pages.
 *
 * The socket belongs to the user of the login session it was opened with, and only from this site's own pages.
 * Each push checks that session is still logged in, so a socket left open after Log Out gets nothing more.
 * Pushes run on one background thread, so sending never holds up the request that saved the message.
 * A push that fails is not retried: the message is already saved, and the page reloads history when it reconnects.
 */
@ServerEndpoint(value = "/live/messages", configurator = MessageSocket.Handshake.class)
public class MessageSocket {
    private static final Logger LOG = Logger.getLogger(MessageSocket.class.getName());
    private static final String HTTP_SESSION = "httpSession";
    private static final String USER_ID = "userId";

    private static final Map<Integer, Set<Session>> sockets = new ConcurrentHashMap<>();
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "message-push");
        t.setDaemon(true);
        return t;
    });

    @OnOpen
    public void open(Session socket) throws IOException {
        Integer userId = loggedInUser((HttpSession) socket.getUserProperties().get(HTTP_SESSION));
        if (userId == null) {
            socket.close(new CloseReason(CloseReason.CloseCodes.VIOLATED_POLICY, SessionUtil.LOGIN_REQUIRED));
            return;
        }
        socket.getUserProperties().put(USER_ID, userId);
        sockets.computeIfAbsent(userId, id -> ConcurrentHashMap.newKeySet()).add(socket);
    }

    @OnClose
    public void close(Session socket) {
        Object userId = socket.getUserProperties().get(USER_ID);
        if (userId != null) {
            sockets.computeIfPresent((Integer) userId, (id, set) -> {
                set.remove(socket);
                return set.isEmpty() ? null : set;
            });
        }
    }

    /** A new message: both people get it, each with their own unread count for the Messages tab. */
    public static void pushMessage(Conversation c, Message m) {
        worker.execute(() -> {
            for (int user : List.of(c.getBuyerId(), c.getSellerId())) {
                deliver(user, Map.of("type", "message", "message", m));
            }
        });
    }

    /** The user read a conversation: their other tabs clear its dot and update the count. */
    public static void pushRead(int userId, int conversationId) {
        worker.execute(() -> deliver(userId, Map.of("type", "read", "conversationId", conversationId)));
    }

    /** Called by AppStartup when Tomcat stops the application. */
    public static void shutdown() {
        worker.shutdownNow();
    }

    private static void deliver(int userId, Map<String, Object> event) {
        Set<Session> open = sockets.get(userId);
        if (open == null || open.isEmpty()) return;   // nobody to tell: skip the database
        String json;
        try {
            Map<String, Object> body = new HashMap<>(event);
            body.put("unreadConversations", new MessageDAO().unreadCount(userId));
            json = BaseServlet.GSON.toJson(body);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Could not prepare a message event for user " + userId, e);
            return;
        }
        for (Session socket : open) {
            if (!socket.isOpen() || !Integer.valueOf(userId).equals(
                    loggedInUser((HttpSession) socket.getUserProperties().get(HTTP_SESSION)))) {
                closeQuietly(socket);
                continue;
            }
            try {
                synchronized (socket) {
                    socket.getBasicRemote().sendText(json);
                }
            } catch (IOException | RuntimeException e) {
                LOG.log(Level.FINE, "A message socket went away while sending", e);
                closeQuietly(socket);
            }
        }
    }

    /** The user id of a login session, or null if there is none or it has ended (Log Out, timeout). */
    private static Integer loggedInUser(HttpSession http) {
        if (http == null) return null;
        try {
            return http.getAttribute(BaseServlet.SESSION_USER_ID) instanceof Integer id ? id : null;
        } catch (IllegalStateException ended) {
            return null;
        }
    }

    private static void closeQuietly(Session socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // already gone
        }
    }

    /**
     * Keeps the login session with the socket, but only for a page from this site. Browsers send the login
     * cookie with every WebSocket request, so without the Origin check another website could open this socket
     * in a logged-in user's browser and read their messages.
     */
    public static final class Handshake extends ServerEndpointConfig.Configurator {
        @Override
        public void modifyHandshake(ServerEndpointConfig config, HandshakeRequest request, HandshakeResponse response) {
            if (sameOrigin(request)) config.getUserProperties().put(HTTP_SESSION, request.getHttpSession());
        }

        private static boolean sameOrigin(HandshakeRequest request) {
            String origin = first(request, "Origin");
            String host = first(request, "Host");
            if (origin == null || host == null) return false;
            try {
                return host.equalsIgnoreCase(URI.create(origin).getRawAuthority());
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

        private static String first(HandshakeRequest request, String name) {
            for (Map.Entry<String, List<String>> h : request.getHeaders().entrySet()) {
                if (h.getKey().equalsIgnoreCase(name) && !h.getValue().isEmpty()) return h.getValue().get(0);
            }
            return null;
        }
    }
}
