package edu.usc.marketplace.live;

import jakarta.websocket.OnClose;
import jakarta.websocket.OnError;
import jakarta.websocket.OnOpen;
import jakarta.websocket.Session;
import jakarta.websocket.server.ServerEndpoint;

/**
 * The WebSocket at /live (section 14). Every page opens one, guests included.
 * The browser only listens: anything it sends is ignored, and every change still goes through the normal
 * HTTP requests, which check the login and permissions.
 */
@ServerEndpoint(value = "/live", configurator = SessionConfigurator.class)
public class LiveEndpoint {

    @OnOpen
    public void onOpen(Session tab) {
        LiveHub.add(BroadcastService.userOf(tab), tab);
    }

    @OnClose
    public void onClose(Session tab) {
        LiveHub.remove(BroadcastService.userOf(tab), tab);
    }

    @OnError
    public void onError(Session tab, Throwable error) {
        LiveHub.remove(BroadcastService.userOf(tab), tab);
    }
}
