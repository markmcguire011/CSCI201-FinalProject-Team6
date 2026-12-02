/*
 * nav.js: draws the same navigation bar on every page (section 16).
 * Needs toast.js and api.js. Each page includes:
 *   <header id="site-nav"></header>
 *   <script src="js/toast.js"></script>
 *   <script src="js/api.js"></script>
 *   <script src="js/nav.js"></script>
 *
 * Bar: Browse, Sell, Messages (with the unread count), Saved, the notification bell (logged in only),
 * Admin (administrators only), Profile (the user's initials), and Log In or Log Out.
 *
 * It asks GET api/me who is logged in. That servlet answers {id, fullName, initials, role, unreadConversations,
 * unreadNotifications, ...} or 401 for a guest. Pages can wait for the same answer: const me = await Nav.ready;
 *
 * Every page keeps one live connection, the WebSocket ws .../live (section 14), guests included:
 *   listing.created / listing.updated / listing.status / rating.updated
 *       re-sent as a "marketplace-change" window event; detail is the event's data plus its type, so a page can
 *       update in place (browse.js) or reload (profile, saved, the open pop-up)
 *   message.new / message.read      the Messages count updates here, and each is re-sent as a "marketplace-message"
 *       window event {type: "message" or "read", ...} for messages.js; "connected" is sent after every (re)connect
 *   notification.new                the bell's count updates here, and a notice shows each new notification
 * If the connection drops it reconnects after 2, 4, then 8 seconds, doubling up to every 30 seconds.
 */
const Nav = (() => {
  // Page addresses. Change them here if a page has a different file name.
  const PAGES = {
    browse: "index.html",
    sell: "listing-form.html",
    messages: "messages.html",
    saved: "saved.html",
    profile: "profile.html",
    admin: "admin.html",
    login: "login.html",
  };
  const ME_URL = "api/me";
  const LOGOUT_URL = "api/logout";
  const NOTIFICATIONS_URL = "api/notifications";

  let unreadBadge = null;
  let bell = null, bellBadge = null, panel = null, unreadNotifications = 0;

  function link(page, label, extraClass) {
    const a = document.createElement("a");
    a.href = PAGES[page];
    a.textContent = label;
    a.className = "nav-link" + (extraClass ? " " + extraClass : "");
    const current = location.pathname.split("/").pop() || PAGES.browse;
    if (current === PAGES[page]) {
      a.classList.add("nav-active");
      a.setAttribute("aria-current", "page");
    }
    return a;
  }

  function render(me) {
    let header = document.getElementById("site-nav");
    if (!header) {
      header = document.createElement("header");
      header.id = "site-nav";
      document.body.prepend(header);
    }
    header.textContent = "";

    const nav = document.createElement("nav");
    nav.className = "nav";
    nav.setAttribute("aria-label", "Main");

    const brand = document.createElement("a");
    brand.href = PAGES.browse;
    brand.className = "nav-brand";
    brand.textContent = "USC Marketplace";
    nav.appendChild(brand);

    const links = document.createElement("div");
    links.className = "nav-links";
    links.appendChild(link("browse", "Browse"));
    links.appendChild(link("sell", "Sell"));

    const messages = link("messages", "Messages");
    unreadBadge = document.createElement("span");
    unreadBadge.className = "nav-badge";
    unreadBadge.hidden = true;
    messages.appendChild(unreadBadge);
    links.appendChild(messages);

    links.appendChild(link("saved", "Saved"));

    if (me) {
      links.appendChild(bellButton());
      if (me.role === "ADMIN") links.appendChild(link("admin", "Admin"));

      const profile = link("profile", me.initials || "Me", "nav-avatar");
      profile.title = me.fullName ? me.fullName + "'s profile" : "Profile";
      profile.setAttribute("aria-label", "Profile");
      links.appendChild(profile);

      const logout = document.createElement("button");
      logout.type = "button";
      logout.className = "nav-link nav-button";
      logout.textContent = "Log Out";
      logout.addEventListener("click", logOut);
      links.appendChild(logout);

      setUnread(me.unreadConversations || 0);
      setNotifications(me.unreadNotifications || 0);
    } else {
      bell = panel = null;
      links.appendChild(link("login", "Log In", "nav-login"));
    }

    nav.appendChild(links);
    header.appendChild(nav);
    if (me) header.appendChild(panel);
  }

  // ----- the notification bell -----

  const BELL_ICON = '<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true" fill="none" stroke="currentColor" '
      + 'stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M6 8a6 6 0 0 1 12 0c0 7 3 9 3 9H3s3-2 3-9"/>'
      + '<path d="M10.3 21a1.94 1.94 0 0 0 3.4 0"/></svg>';

  function bellButton() {
    bell = document.createElement("button");
    bell.type = "button";
    bell.className = "nav-link nav-bell";
    bell.innerHTML = BELL_ICON;   // a fixed icon, never user text
    bell.setAttribute("aria-haspopup", "true");
    bell.setAttribute("aria-expanded", "false");
    bell.setAttribute("aria-controls", "nav-notifications");
    bellBadge = document.createElement("span");
    bellBadge.className = "nav-badge";
    bellBadge.hidden = true;
    bell.appendChild(bellBadge);
    bell.addEventListener("click", () => (panel.hidden ? openPanel() : closePanel()));

    panel = document.createElement("section");
    panel.id = "nav-notifications";
    panel.className = "nav-panel";
    panel.setAttribute("aria-label", "Notifications");
    panel.hidden = true;
    return bell;
  }

  function setNotifications(count) {
    unreadNotifications = count;
    if (!bell) return;
    bellBadge.hidden = !count;
    bellBadge.textContent = count > 99 ? "99+" : String(count);
    bell.setAttribute("aria-label", count ? "Notifications, " + count + " unread" : "Notifications");
  }

  /** "just now", "5 minutes ago", "yesterday", ... */
  function ago(time) {
    const seconds = (new Date(time) - Date.now()) / 1000;
    const words = new Intl.RelativeTimeFormat("en", { numeric: "auto" });
    for (const [unit, size] of [["day", 86400], ["hour", 3600], ["minute", 60]]) {
      if (Math.abs(seconds) >= size) return words.format(Math.round(seconds / size), unit);
    }
    return "just now";
  }

  function drawPanel(notes) {
    panel.textContent = "";
    const title = document.createElement("h2");
    title.className = "nav-panel-title";
    title.textContent = "Notifications";
    panel.appendChild(title);
    if (!notes.length) {
      const empty = document.createElement("p");
      empty.className = "nav-panel-empty";
      empty.textContent = "No notifications yet. Save a listing to hear when its price drops or it sells.";
      panel.appendChild(empty);
      return;
    }
    const list = document.createElement("ul");
    list.className = "nav-panel-list";
    for (const n of notes) {
      const item = document.createElement(n.link ? "a" : "div");
      item.className = "nav-note" + (n.read ? "" : " nav-note-unread");
      if (n.link) item.href = n.link;
      const text = document.createElement("span");
      text.textContent = n.text;
      const time = document.createElement("time");
      time.dateTime = n.createdAt;
      time.textContent = ago(n.createdAt);
      item.append(text, time);
      const li = document.createElement("li");
      li.appendChild(item);
      list.appendChild(li);
    }
    panel.appendChild(list);
  }

  async function openPanel() {
    panel.hidden = false;
    bell.setAttribute("aria-expanded", "true");
    if (!panel.childElementCount) panel.textContent = "Loading…";
    try {
      const data = await Api.get(NOTIFICATIONS_URL, { silent: true });
      if (panel.hidden) return;
      drawPanel(data.notifications);   // still shows which ones were new
      if (data.unreadCount) {
        await Api.post(NOTIFICATIONS_URL + "/read", {}, { silent: true });
        setNotifications(0);
      }
    } catch (e) {
      panel.textContent = e.message;
    }
  }

  function closePanel() {
    if (!panel || panel.hidden) return;
    panel.hidden = true;
    bell.setAttribute("aria-expanded", "false");
  }

  document.addEventListener("click", (e) => {
    if (panel && !panel.hidden && !panel.contains(e.target) && !bell.contains(e.target)) closePanel();
  });
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape" && panel && !panel.hidden) { closePanel(); bell.focus(); }
  });

  /** The server pushed a new unread count. A higher one means something new arrived: show each new one. */
  async function onUnreadPushed(count) {
    const added = count - unreadNotifications;
    setNotifications(count);
    if (added <= 0) return;
    try {
      const data = await Api.get(NOTIFICATIONS_URL, { silent: true });
      const fresh = data.notifications.filter((n) => !n.read).slice(0, Math.min(added, 3));
      fresh.reverse().forEach((n) => Toast.show(n.text, "info"));   // oldest first, so the newest ends up at the bottom
      if (panel && !panel.hidden) drawPanel(data.notifications);
    } catch (e) {
      // the badge is already right; the notice is skipped
    }
  }

  // ----- the live connection -----

  const FIRST_RETRY_MS = 2000, MAX_RETRY_MS = 30000;
  let delay = FIRST_RETRY_MS, stopped = false, socket, timer, openedBefore = false;
  const change = (data) => window.dispatchEvent(new CustomEvent("marketplace-change", { detail: data }));

  /** After a reconnect a push may have been missed while the connection was down. */
  async function resyncBell() {
    try { setNotifications((await Api.get(NOTIFICATIONS_URL, { silent: true })).unreadCount); }
    catch (e) { /* keep the old count */ }
  }

  function connect() {
    const address = new URL("live", location.href);
    address.protocol = location.protocol === "https:" ? "wss:" : "ws:";
    socket = new WebSocket(address);
    socket.onopen = () => {
      delay = FIRST_RETRY_MS;
      change({});   // something may have changed before the connection opened or while it was down: reload
      if (openedBefore && bell) resyncBell();
      openedBefore = true;
      window.dispatchEvent(new CustomEvent("marketplace-message", { detail: { type: "connected" } }));
    };
    socket.onmessage = (e) => {
      let event;
      try { event = JSON.parse(e.data); } catch (err) { return; }
      const data = event.data || {};
      switch (event.type) {
        case "listing.created": case "listing.updated": case "listing.status": case "rating.updated":
          change({ ...data, type: event.type });
          break;
        case "message.new": case "message.read":
          if (typeof data.unreadConversations === "number") setUnread(data.unreadConversations);
          window.dispatchEvent(new CustomEvent("marketplace-message",
            { detail: { ...data, type: event.type === "message.new" ? "message" : "read" } }));
          break;
        case "notification.new":
          onUnreadPushed(data.count);
          break;
      }
    };
    socket.onclose = () => {
      if (stopped) return;
      timer = setTimeout(connect, delay);
      delay = Math.min(MAX_RETRY_MS, delay * 2);
    };
  }
  window.addEventListener("pagehide", () => { stopped = true; clearTimeout(timer); socket?.close(); });
  window.addEventListener("pageshow", () => { stopped = false; connect(); });

  /** Updates the number next to Messages; messaging code calls this when a new message arrives. */
  function setUnread(count) {
    if (!unreadBadge) return;
    unreadBadge.hidden = !count;
    unreadBadge.textContent = count > 99 ? "99+" : String(count);
    unreadBadge.setAttribute("aria-label", count + (count === 1 ? " unread conversation" : " unread conversations"));
  }

  async function logOut() {
    try {
      await Api.post(LOGOUT_URL);
      Toast.flash("Logged out.");
      location.href = PAGES.browse;
    } catch (e) {
      // api.js already showed the error
    }
  }

  async function loadUser() {
    try {
      return await Api.get(ME_URL, { silent: true });
    } catch (e) {
      if (e.status !== 401) Toast.error(e.message);
      return null;   // guest
    }
  }

  // Draw the guest bar right away so the page never jumps, then update it once the user is known.
  const ready = new Promise((resolve) => {
    document.addEventListener("DOMContentLoaded", async () => {
      render(null);
      const me = await loadUser();
      if (me) render(me);
      resolve(me);
    });
  });

  return { ready, setUnread, PAGES };
})();
