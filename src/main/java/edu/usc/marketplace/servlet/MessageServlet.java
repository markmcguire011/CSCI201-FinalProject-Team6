package edu.usc.marketplace.servlet;

import edu.usc.marketplace.dao.MessageDAO;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.Message;
import edu.usc.marketplace.service.MessagingService;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Messages (section 12). AuthFilter allows these only for verified members (MESSAGE).
 *
 *   GET  /api/messages?conversationId=7[&beforeId=120]  50 messages, oldest first. Answers {messages, hasMore}
 *   POST /api/messages  {"conversationId": 7, "body": "Is this still available?"}  Answers 201 with the saved Message.
 *        The message also reaches both people's open pages over the live connection /live (message.new).
 */
@WebServlet("/api/messages")
public class MessageServlet extends BaseServlet {
    private static final long serialVersionUID = 1L;

    private transient MessagingService messaging;

    @Override
    public void init() {
        messaging = new MessagingService();
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int userId = SessionUtil.requireUserId(req);
        List<Message> page = messaging.history(userId, conversationId(intParam(req, "conversationId", null)),
                intParam(req, "beforeId", null));
        sendJson(resp, Map.of("messages", page, "hasMore", page.size() == MessageDAO.PAGE_SIZE));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int userId = SessionUtil.requireUserId(req);
        SendRequest body = readJson(req, SendRequest.class);
        sendJson(resp, HttpServletResponse.SC_CREATED, messaging.send(userId, conversationId(body.conversationId), body.body));
    }

    private static int conversationId(Integer id) {
        if (id == null) throw new ValidationException("Choose a conversation.");
        return id;
    }

    private record SendRequest(Integer conversationId, String body) {}
}
