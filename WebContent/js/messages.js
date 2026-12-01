/*
 * messages.js: the Messages page (section 12). Needs toast.js, api.js and nav.js.
 *
 * messages.html?conversationId=7 opens that conversation (Message Seller links here).
 * New messages arrive over the socket nav.js keeps open, as "marketplace-message" events on window:
 *   {type: "message", message, unreadConversations}, {type: "read", conversationId, unreadConversations},
 *   {type: "connected"} after every (re)connect, when anything may have been missed.
 */
(() => {
  const MAX = 1000;
  const $ = (id) => document.getElementById(id);
  const messenger = $("messenger");
  const list = $("thread-messages");
  const scroller = $("thread-scroll");
  const body = $("compose-body");
  const send = $("compose-send");

  let me = null;
  let current = null;        // InboxEntry of the open conversation
  let oldestId = null;       // for "Load older messages"
  const shown = new Set();   // message ids on screen, so a message from the socket and the POST shows once

  const length = (text) => [...text.trim()].length;   // characters as the server counts them
  const NO_PHOTO = "data:image/svg+xml," + encodeURIComponent(
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 48 48"><rect width="48" height="48" fill="#e2e2e2"/></svg>');

  function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined) node.textContent = text;   // never innerHTML: messages are user text
    return node;
  }

  /** "3:42 PM" today, "Nov 3" this year, "Nov 3, 2025" before that. */
  function when(iso) {
    if (!iso) return "";
    const d = new Date(iso), now = new Date();
    if (d.toDateString() === now.toDateString()) return d.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
    const opts = { month: "short", day: "numeric" };
    if (d.getFullYear() !== now.getFullYear()) opts.year = "numeric";
    return d.toLocaleDateString([], opts);
  }

  // ----- inbox -----

  async function loadInbox() {
    const entries = await Api.get("api/conversations", { silent: true }).catch((e) => { Toast.error(e.message); return null; });
    if (!entries) return;
    $("inbox-empty").hidden = entries.length > 0;
    $("inbox-list").replaceChildren(...entries.map(row));
  }

  function row(entry) {
    const li = el("li");
    const button = el("button", "inbox-row" + (entry.unread ? " unread" : ""));
    button.type = "button";
    if (current && current.conversationId === entry.conversationId) button.setAttribute("aria-current", "true");
    const img = el("img", "inbox-photo");
    img.src = entry.listingPhotoUrl || NO_PHOTO;
    img.alt = "";
    const time = el("span", "inbox-time", when(entry.lastMessageAt));
    if (entry.unread) {
      const dot = el("span", "unread-dot");
      dot.setAttribute("aria-label", "Unread");
      dot.setAttribute("role", "img");
      time.append(dot);
    }
    button.append(img, el("span", "inbox-title", entry.listingTitle), time,
      el("span", "inbox-name", entry.otherName), el("span", "inbox-last", entry.lastMessage || ""));
    button.addEventListener("click", () => open(entry.conversationId));
    li.append(button);
    return li;
  }

  // ----- open conversation -----

  async function open(id) {
    let entry, page;
    try {
      [entry, page] = await Promise.all([
        Api.get("api/conversations/" + id, { silent: true }),
        Api.get("api/messages?conversationId=" + id, { silent: true }),
      ]);
    } catch (e) {
      Toast.error(e.message);
      return;
    }
    current = entry;
    history.replaceState(null, "", "messages.html?conversationId=" + id);
    messenger.dataset.view = "thread";
    $("thread-placeholder").hidden = true;
    $("thread-body").hidden = false;
    $("thread-photo").src = entry.listingPhotoUrl || NO_PHOTO;
    $("thread-title").textContent = entry.listingTitle;
    $("thread-title").href = "index.html?listing=" + entry.listingId;
    $("thread-name").textContent = entry.otherName;
    showMessagingState(entry.canMessage);

    shown.clear();
    oldestId = null;
    list.replaceChildren();
    addPage(page, false);
    scroller.scrollTop = scroller.scrollHeight;
    document.querySelectorAll(".inbox-row").forEach((b) => b.removeAttribute("aria-current"));
    loadInbox();
    if (entry.canMessage && matchMedia("(min-width: 820px)").matches) body.focus();
    markRead();
  }

  function showMessagingState(on) {
    $("compose").hidden = !on;
    $("thread-off").hidden = on;
  }

  function addPage(page, older) {
    const items = page.messages.filter((m) => !shown.has(m.id)).map(bubble);
    if (older) list.prepend(...items); else list.append(...items);
    if (page.messages.length && (older || oldestId === null)) oldestId = page.messages[0].id;
    $("thread-older").hidden = !page.hasMore;
  }

  function bubble(m) {
    shown.add(m.id);
    const li = el("li", "bubble" + (m.senderId === me.id ? " mine" : ""), m.body);
    const time = el("time", "bubble-time", when(m.sentAt));
    time.dateTime = m.sentAt;
    li.append(time);
    return li;
  }

  function append(m) {
    if (shown.has(m.id)) return;
    const atBottom = scroller.scrollHeight - scroller.scrollTop - scroller.clientHeight < 80;
    list.append(bubble(m));
    if (atBottom || m.senderId === me.id) scroller.scrollTop = scroller.scrollHeight;
  }

  async function loadOlder() {
    const button = $("thread-older");
    button.disabled = true;
    try {
      const page = await Api.get("api/messages?conversationId=" + current.conversationId + "&beforeId=" + oldestId);
      const before = scroller.scrollHeight;
      addPage(page, true);
      scroller.scrollTop += scroller.scrollHeight - before;   // keep the reader's place
    } catch (e) {
      // api.js showed the error
    } finally {
      button.disabled = false;
    }
  }

  /** Only while the user can actually see the conversation. */
  function markRead() {
    if (!current || document.visibilityState !== "visible" || messenger.dataset.view !== "thread" && !wide()) return;
    Api.post("api/conversations/" + current.conversationId + "/read", undefined, { silent: true })
      .then((r) => Nav.setUnread(r.unreadConversations)).catch(() => {});
  }

  const wide = () => matchMedia("(min-width: 820px)").matches;

  // ----- sending -----

  function updateCount() {
    const n = length(body.value);
    const count = $("compose-count");
    count.textContent = n + "/" + MAX;
    count.classList.toggle("counter-over", n > MAX);
    send.disabled = n === 0 || n > MAX;
  }

  async function submit(event) {
    event.preventDefault();
    if (send.disabled || !current) return;
    send.disabled = true;
    try {
      const m = await Api.post("api/messages", { conversationId: current.conversationId, body: body.value }, { silent: true });
      body.value = "";
      append(m);
      loadInbox();
    } catch (e) {
      Toast.error(e.message);
      if (e.status === 409 || e.status === 404) showMessagingState(false);   // the listing just stopped taking messages
    } finally {
      updateCount();
    }
  }

  // ----- live updates -----

  window.addEventListener("marketplace-message", (e) => {
    const event = e.detail;
    if (event.type === "message") {
      if (current && event.message.conversationId === current.conversationId) {
        append(event.message);
        if (event.message.senderId !== me.id) markRead();
      }
      loadInbox();
    } else if (event.type === "read") {
      loadInbox();
    } else if (event.type === "connected" && current) {
      open(current.conversationId);   // catch up on anything sent while disconnected
    }
  });

  // ----- start -----

  function blocked(text, label, href) {
    $("messages-blocked-text").textContent = text;
    $("messages-blocked-link").textContent = label;
    $("messages-blocked-link").href = href;
    $("messages-blocked").hidden = false;
  }

  document.addEventListener("DOMContentLoaded", async () => {
    me = await Nav.ready;
    if (!me) return blocked("Log in to see your messages.", "Log In", "login.html?next=" + encodeURIComponent("messages.html" + location.search));
    if (!me.can || !me.can.MESSAGE) {
      return me.verified ? blocked("You can't use messaging right now.", "Back to Browse", "index.html")
        : blocked("Verify your USC email to use messaging.", "Verify your email", "verify.html");
    }
    messenger.hidden = false;
    body.addEventListener("input", updateCount);
    body.addEventListener("keydown", (e) => {
      if (e.key === "Enter" && !e.shiftKey && !e.isComposing) submit(e);
    });
    $("compose").addEventListener("submit", submit);
    $("thread-older").addEventListener("click", loadOlder);
    $("thread-back").addEventListener("click", () => {
      messenger.dataset.view = "inbox";
      current = null;
      history.replaceState(null, "", "messages.html");
      loadInbox();
    });
    document.addEventListener("visibilitychange", markRead);

    const id = Number(new URLSearchParams(location.search).get("conversationId"));
    await loadInbox();
    if (Number.isSafeInteger(id) && id > 0) open(id);
  });
})();
