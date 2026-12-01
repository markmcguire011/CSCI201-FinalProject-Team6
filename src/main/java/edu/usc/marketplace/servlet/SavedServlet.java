package edu.usc.marketplace.servlet;

import edu.usc.marketplace.exception.AuthException;
import edu.usc.marketplace.exception.ValidationException;
import edu.usc.marketplace.model.Member;
import edu.usc.marketplace.service.SavedListingService;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.util.Map;

/**
 * Saved listings (section 10). AuthFilter has already required a verified member (SAVE).
 *
 *   GET  /api/saved        the Saved page: {"cards": [...]}, newest first. Each card has "available".
 *   POST /api/saved/{id}   {"isSaved": true} saves, {"isSaved": false} unsaves. Answers {"isSaved": ...}.
 */
@WebServlet({"/api/saved", "/api/saved/*"})
public class SavedServlet extends BaseServlet {
    private static final long serialVersionUID = 1L;

    private transient SavedListingService saved;

    @Override
    public void init() {
        saved = new SavedListingService();
    }

    private record SaveRequest(Boolean isSaved) {}

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        var cards = saved.savedPage(member(req).getId()).stream().map(l -> ListingBrowse.Card.from(l, true)).toList();
        sendJson(resp, Map.of("cards", cards));
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        int user = member(req).getId();
        int id = pathId(req);
        SaveRequest body = readJson(req, SaveRequest.class);
        if (body.isSaved == null) throw new ValidationException("Choose a saved state.");
        if (body.isSaved) saved.save(user, id);
        else saved.unsave(user, id);
        sendJson(resp, Map.of("isSaved", body.isSaved));
    }

    private static Member member(HttpServletRequest req) {
        if (SessionUtil.visitor(req) instanceof Member m) return m;
        throw new AuthException(SessionUtil.LOGIN_REQUIRED);
    }
}
