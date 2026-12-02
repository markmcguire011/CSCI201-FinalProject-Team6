package edu.usc.marketplace.live;

import edu.usc.marketplace.servlet.BaseServlet;
import jakarta.servlet.http.HttpSession;
import jakarta.websocket.HandshakeResponse;
import jakarta.websocket.server.HandshakeRequest;
import jakarta.websocket.server.ServerEndpointConfig;

import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * Runs during the WebSocket handshake (section 14): copies the logged-in user's user_id from the login session.
 * Guests get none.
 *
 * Only a page from this site counts as logged in. Browsers send the login cookie with every WebSocket request, so
 * without the Origin check another website could open /live in a logged-in user's browser and read their messages.
 * Tomcat passes a per-connection copy of the config here, so each connection keeps its own user.
 */
public class SessionConfigurator extends ServerEndpointConfig.Configurator {
    static final String USER_ID = "userId";
    static final String HTTP_SESSION = "httpSession";

    @Override
    public void modifyHandshake(ServerEndpointConfig config, HandshakeRequest request, HandshakeResponse response) {
        Map<String, Object> props = config.getUserProperties();
        props.remove(USER_ID);
        props.remove(HTTP_SESSION);
        if (!sameOrigin(request) || !(request.getHttpSession() instanceof HttpSession http)) return;
        try {
            if (http.getAttribute(BaseServlet.SESSION_USER_ID) instanceof Integer id) {
                props.put(USER_ID, id);
                props.put(HTTP_SESSION, http);
            }
        } catch (IllegalStateException ended) {
            // the session ended during the handshake: a guest
        }
    }

    static boolean sameOrigin(HandshakeRequest request) {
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
