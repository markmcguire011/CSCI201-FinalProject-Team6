package edu.usc.marketplace.servlet;

import edu.usc.marketplace.exception.NotFoundException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.service.MessagingService;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * Conversations (section 12). AuthFilter allows these only for verified members (MESSAGE).
 *
 *   GET  /api/conversations            the inbox, newest message first: a list of InboxEntry
 *   GET  /api/conversations/{id}       one conversation's header (InboxEntry), also before its first message
 *   POST /api/conversations            {"listingId": 42}: Message Seller. Answers {"conversationId": 7}
 *   POST /api/conversations/{id}/read  marks the other person's messages read. Answers {"unreadConversations": 2}
 */
@WebServlet({"/api/conversations", "/api/conversations/*"})
public class ConversationServlet extends BaseServlet {
    private static final long serialVersionUID = 1L;

    private transient MessagingService messaging;

    @Override
    public void init() {
        messaging = new MessagingService();
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int userId = SessionUtil.requireUserId(req);
        String path = req.getPathInfo();
        if (path == null || path.equals("/")) {
            sendJson(resp, messaging.inbox(userId));
        } else if (path.matches("/[0-9]+")) {
            sendJson(resp, messaging.conversation(userId, pathId(req)));
        } else {
            throw new NotFoundException("Page not found.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int userId = SessionUtil.requireUserId(req);
        String path = req.getPathInfo();
        if (path == null || path.equals("/")) {
            OpenRequest body = readJson(req, OpenRequest.class);
            if (body.listingId == null) throw new ValidationException("Choose a listing.");
            sendJson(resp, Map.of("conversationId", messaging.openConversation(userId, body.listingId)));
        } else if (path.matches("/[0-9]+/read")) {
            messaging.markRead(userId, pathId(req));
            sendJson(resp, Map.of("unreadConversations", messaging.unreadCount(userId)));
        } else {
            throw new NotFoundException("Page not found.");
        }
    }

    private record OpenRequest(Integer listingId) {}
}
