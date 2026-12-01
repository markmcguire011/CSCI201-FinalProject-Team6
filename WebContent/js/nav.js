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
 * For members who can message, it keeps the WebSocket live/messages open: the unread count stays current on
 * every page, and each event is passed on as a "marketplace-message" event on window (messages.js uses them).
 *
 * Every page also keeps the live connection (ws .../live). Listing changes are re-sent as a
 * "marketplace-change" window event for the page to reload; the bell's unread count is handled here, and a
 * notice pops up when a new notification arrives.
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

  let delay = 2000, stopped = false, socket, timer, openedBefore = false;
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
      delay = 2000; change({});
      if (openedBefore && bell) resyncBell();
      openedBefore = true;
    };
    socket.onmessage = (e) => {
      const event = JSON.parse(e.data);
      if (["listing.created", "listing.updated", "listing.status"].includes(event.type)) change(event.data);
      if (event.type === "review.created" || event.type === "rating.updated") change({});
      if (event.type === "notification.unread") onUnreadPushed(event.data.count);
    };
    socket.onclose = () => {
      if (!stopped) { timer = setTimeout(connect, delay); delay = Math.min(8000, delay * 2); }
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

  /** The live/messages socket. Reconnects with a growing wait (2 s up to 30 s) and says "connected" each time. */
  function listen() {
    let delay = 2000, timer, socket, stopped = false;
    function connect() {
      const address = new URL("live/messages", location.href);
      address.protocol = location.protocol === "https:" ? "wss:" : "ws:";
      socket = new WebSocket(address);
      socket.onopen = () => {
        delay = 2000;
        window.dispatchEvent(new CustomEvent("marketplace-message", { detail: { type: "connected" } }));
      };
      socket.onmessage = (e) => {
        const event = JSON.parse(e.data);
        if (typeof event.unreadConversations === "number") setUnread(event.unreadConversations);
        window.dispatchEvent(new CustomEvent("marketplace-message", { detail: event }));
      };
      socket.onclose = (e) => {
        if (stopped || e.code === 1008) return;   // 1008: logged out, nothing to listen for
        timer = setTimeout(connect, delay);
        delay = Math.min(30000, delay * 2);
      };
    }
    window.addEventListener("pagehide", () => { stopped = true; clearTimeout(timer); socket.close(); });
    window.addEventListener("pageshow", (e) => { if (e.persisted) { stopped = false; connect(); } });
    connect();
  }

  // Draw the guest bar right away so the page never jumps, then update it once the user is known.
  const ready = new Promise((resolve) => {
    document.addEventListener("DOMContentLoaded", async () => {
      render(null);
      const me = await loadUser();
      if (me) render(me);
      resolve(me);
      if (me && me.can && me.can.MESSAGE) listen();
    });
  });

  return { ready, setUnread, PAGES };
})();
