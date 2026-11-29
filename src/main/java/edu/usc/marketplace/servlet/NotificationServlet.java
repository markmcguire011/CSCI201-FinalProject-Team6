package edu.usc.marketplace.servlet;

import edu.usc.marketplace.dao.NotificationDAO;
import edu.usc.marketplace.exception.NotFoundException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * The bell in the navigation bar. Any logged-in user, verified or not (AccessPolicy: notifications).
 *
 *   GET  /api/notifications        {"unreadCount": 3, "notifications": [the 20 newest]}
 *   POST /api/notifications/read   marks them all read. Answers {"unreadCount": 0}.
 */
@WebServlet({"/api/notifications", "/api/notifications/*"})
public class NotificationServlet extends BaseServlet {
    private static final long serialVersionUID = 1L;

    private transient NotificationDAO notifications;

    @Override
    public void init() {
        notifications = new NotificationDAO();
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int user = SessionUtil.requireUserId(req);
        sendJson(resp, Map.of("unreadCount", notifications.unreadCount(user), "notifications", notifications.recent(user)));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int user = SessionUtil.requireUserId(req);
        if (!"/read".equals(req.getPathInfo())) throw new NotFoundException("Page not found.");
        notifications.markRead(user);
        sendJson(resp, Map.of("unreadCount", 0));
    }
}
