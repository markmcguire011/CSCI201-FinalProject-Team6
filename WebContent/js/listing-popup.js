const ListingPopup = (() => {
  let dialog, panel, openId, opener, scroll, version, photo = 0, request = 0;
  const label = value => value.charAt(0) + value.slice(1).toLowerCase();
  const url = id => "api/listings/" + encodeURIComponent(id);
  const change = data => window.dispatchEvent(new CustomEvent("marketplace-change", {detail:data}));
  const save = (id, desired) => Api.post("api/saved/" + encodeURIComponent(id), {isSaved:desired}, {silent:true});

  function node(tag, text) {
    const el = document.createElement(tag);
    if (text != null) el.textContent = text;
    return el;
  }
  function button(text, fn) {
    const el = node("button", text);
    el.type = "button"; el.onclick = fn;
    return el;
  }
  function signIn(id, verify) {
    const next = new URL(location.href);
    next.searchParams.set("listing", id);
    const page = next.pathname.split("/").pop() || "index.html";
    location.href = (verify ? "verify.html" : Nav.PAGES.login) + "?next=" + encodeURIComponent(page + next.search);
  }
  function setAddress(id) {
    const address = new URL(location.href);
    if (id) address.searchParams.set("listing", id); else address.searchParams.delete("listing");
    history.replaceState(null, "", address);
  }

  async function open(id, origin) {
    if (!dialog) {
      opener = origin; scroll = window.scrollY;
      dialog = node("dialog"); dialog.className = "listing-dialog"; dialog.setAttribute("aria-label", "Listing details");
      const close = button("Close", () => dialog.close());
      close.className = "close"; panel = node("div"); panel.setAttribute("aria-live", "polite");
      dialog.append(close, panel); document.body.append(dialog);
      dialog.onclick = e => {
        const box = dialog.getBoundingClientRect();
        if (e.target === dialog && (e.clientX < box.left || e.clientX > box.right || e.clientY < box.top || e.clientY > box.bottom)) dialog.close();
      };
      dialog.onclose = () => {
        request++; openId = null; version = null;
        dialog.remove(); dialog = null; panel = null; setAddress(null);
        const focus = opener?.isConnected ? opener : document.querySelector("#results, #listings");
        if (focus) { focus.tabIndex = focus.tabIndex < 0 ? -1 : focus.tabIndex; focus.focus({preventScroll:true}); }
        window.scrollTo(0, scroll);
      };
      dialog.showModal();
    }
    openId = id; version = null; photo = 0; setAddress(id);
    panel.textContent = "Loading listing…";
    await refresh();
  }

  async function refresh() {
    if (!openId) return;
    const ticket = ++request;
    panel.inert = true;
    try {
      const data = await Api.get(url(openId) + "/popup", {silent:true});
      if (ticket !== request) return;
      version = data.details.version; render(data);
    } catch (err) {
      if (ticket !== request) return;
      version = null; panel.replaceChildren(node("p", err.message));
      if (err.status !== 404) panel.append(button("Retry", refresh));
    } finally { if (ticket === request && panel) panel.inert = false; }
  }

  function gallery(l) {
    const box = node("div"); box.className = "listing-gallery";
    function draw() {
      box.replaceChildren();
      if (!l.photos.length) { box.textContent = "No photo"; return; }
      if (photo >= l.photos.length) photo = 0;
      const img = node("img"); img.src = l.photos[photo].url; img.alt = l.title + ", photo " + (photo+1);
      box.append(img);
      if (l.photos.length > 1) {
        const nav = node("nav"); nav.setAttribute("aria-label", "Listing photos");
        l.photos.forEach((_, i) => {
          const select = button("Photo " + (i+1), () => { photo = i; draw(); });
          select.disabled = (photo === i); nav.append(select);
        });
        box.append(nav);
      }
    }
    draw(); return box;
  }

  function statusForm(data) {
    const l = data.details, form = node("form");
    form.className = "status-form";
    const status = node("select"); status.name = "status";
    const statuses = l.status === "EXPIRED" ? ["EXPIRED", "AVAILABLE"] : ["AVAILABLE","PENDING","SOLD","INACTIVE"];
    statuses.filter(s => s !== "SOLD" || l.status !== "INACTIVE" || data.saleRecorded)
        .forEach(s => status.add(new Option(label(s), s, false, s === l.status)));
    const heading = node("label","Listing status"); heading.append(status); form.append(heading);
    const sale = node("fieldset"); sale.append(node("legend","Complete the sale"));
    const buyer = node("select"); buyer.name = "buyerId"; buyer.required = true;
    buyer.add(new Option("Choose a buyer",""));
    data.choices.forEach(c => buyer.add(new Option(c.name,c.id)));
    const buyerLabel = node("label","Buyer from this listing’s conversations"); buyerLabel.append(buyer);
    const proof = node("input"); proof.type = "file"; proof.accept = "image/jpeg,image/png,application/pdf"; proof.name = "proof"; proof.required = true;
    const proofLabel = node("label","Private payment proof (JPG, PNG or PDF, up to 5 MB)"); proofLabel.append(proof);
    sale.append(buyerLabel,proofLabel);
    const submit = node("button","Update status"), error = node("p"); error.setAttribute("role","alert");
    function select() {
      sale.hidden = sale.disabled = status.value !== "SOLD" || data.saleRecorded;
      submit.disabled = status.value === l.status || (!sale.disabled && (!buyer.value || !proof.files.length));
    }
    status.onchange = select; select(); form.append(sale,submit,error);
    buyer.onchange = proof.onchange = select;
    form.onsubmit = async e => {
      e.preventDefault(); const fields = new FormData(form); fields.set("version",l.version);
      submit.disabled = true;
      try {
        await Api.upload(url(l.id) + "/status",fields,{silent:true});
        change({id:l.id}); Toast.success("Listing status updated.");
      } catch (err) {
        error.textContent = err.message; select();
        if (err.status === 409) error.append(" ",button("Refresh listing",refresh));
      }
    };
    return form;
  }

  function render(data) {
    const l = data.details, p = data.permissions;
    panel.replaceChildren(node("h2",l.title), gallery(l), node("p","$" + l.price + " · " + label(l.status)), node("p",l.description));
    const fields = node("dl");
    for (const [key,value] of Object.entries({Category:l.category, Condition:l.condition, Course:l.courseCode,
            Pickup:l.pickupSpot, Posted:new Date(l.createdAt).toLocaleString()})) {
      if (value) fields.append(node("dt",key),node("dd",value));
    }
    const seller = node("a",l.sellerName); seller.href = Nav.PAGES.profile + "?id=" + l.sellerId;
    const rating = data.reviewCount ? data.sellerRating.toFixed(1) + " (" + data.reviewCount + (data.reviewCount === 1 ? " review)" : " reviews)") : "No reviews yet";
    panel.append(fields,seller,document.createTextNode(" · " + rating));
    const actions = node("div"); actions.className = "listing-actions"; panel.append(actions);
    function action(title, reason, fn) {
      const b = button(title, async () => {
        b.disabled = true;
        try { await fn(); } catch (err) { Toast.error(err.message); }
        finally { if (b.isConnected) b.disabled = false; }
      });
      actions.append(b);
      if (reason) { b.disabled = true; actions.append(node("span",reason)); }
      return b;
    }
    if (p.reportReason === "Login required") {
      actions.append(button("Log in to continue", () => signIn(l.id,false))); return;
    }
    if (!l.owner) {
      if (p.messageReason?.startsWith("Verify")) actions.append(button("Verify your USC email to continue", () => signIn(l.id,true)));
      else {
        action("Message Seller",p.messageReason,async () => {
          const result = await Api.post("api/conversations",{listingId:l.id}, {silent:true});
          if (openId === l.id) location.href = Nav.PAGES.messages + "?conversationId=" + result.conversationId;
        });
        const saveButton = action(data.isSaved ? "♥ Saved" : "♡ Save",p.saveReason,async () => {
          await save(l.id,!data.isSaved); change({id:l.id});
        });
        drawHeart(saveButton, data.isSaved, l.title);
      }
    }
    // The buyer of a Sold listing who has not reviewed it yet (section 13).
    if (data.canReview) actions.append(button("Review seller", () => { location.href = "review.html?listing=" + l.id; }));
    action("Report listing",p.reportReason,() => ReportDialog.open("LISTING",l.id,l.title));
    if (p.canChangeStatus) panel.append(statusForm(data));
  }

  /** Filled heart means saved. */
  function drawHeart(b, saved, title) {
    b.classList.add("heart");
    b.textContent = saved ? "♥ Saved" : "♡ Save";
    b.setAttribute("aria-pressed", String(saved));
    b.setAttribute("aria-label", (saved ? "Saved: " : "Save ") + title);
  }

  /**
   * The heart on a listing card. l needs listingId, title and isSaved; isSaved is updated after each click.
   * Guests go to the login page ("Log in to continue."), unverified members to the Verify page.
   */
  function heart(l, me, onChange) {
    const b = button("", async () => {
      if (!me) { Toast.flash("Log in to continue.", "info"); signIn(l.listingId, false); return; }
      if (!me.can?.SAVE) { signIn(l.listingId, true); return; }
      b.disabled = true;
      try {
        l.isSaved = (await save(l.listingId, !l.isSaved)).isSaved;
        drawHeart(b, l.isSaved, l.title);
        onChange?.(l);
      } catch (err) { Toast.error(err.message); }
      finally { b.disabled = false; }
    });
    drawHeart(b, l.isSaved, l.title);
    return b;
  }

  /**
   * A listing card (Browse and Saved): photo, title that opens the pop-up, price with a Pending or Sold badge,
   * and the heart. A card with available === false (Saved page) says "No longer available" and cannot be opened.
   */
  function card(l, me, onSavedChange) {
    const available = l.available !== false;
    const el = node("article");
    el.className = "card" + (available ? "" : " unavailable");
    el.dataset.listingId = l.listingId;
    if (l.firstPhotoUrl) {
      const img = node("img"); img.src = l.firstPhotoUrl; img.alt = ""; img.loading = "lazy"; el.append(img);
    } else {
      const empty = node("div", available ? "No photo" : ""); empty.className = "card-placeholder"; el.append(empty);
    }
    const body = node("div"); body.className = "card-body";
    if (available) {
      const title = button(l.title, () => open(l.listingId, title)); title.className = "listing-open";
      const price = node("p"); price.className = "card-price-row";
      const amount = node("span", "$" + l.priceDollars); amount.className = "card-price";
      price.append(amount);
      const meta = node("p", [l.category, l.sellerFirstName, new Date(l.createdAt).toLocaleDateString()].join(" · "));
      meta.className = "card-meta";
      body.append(title, price, meta);
      setCardStatus(el, l.status);
    } else {
      const title = node("p", l.title); title.className = "card-title";
      const note = node("span", "No longer available"); note.className = "status-badge";
      body.append(title, note);
    }
    if (me?.id !== l.sellerId) body.append(heart(l, me, onSavedChange));
    el.append(body);
    return el;
  }

  /**
   * Shows a status on a card in place (section 14): a Pending, Sold, Inactive, Expired or Removed badge, and the
   * card greys out once the listing can no longer be bought. Used when the card is drawn and when a live
   * listing.status event arrives, so the feed does not jump.
   */
  function setCardStatus(el, status) {
    const row = el.querySelector(".card-price-row");
    if (!row || !status) return;
    const old = row.querySelector(".status-badge");
    if (old) old.remove();
    el.classList.toggle("sold", ["SOLD", "INACTIVE", "EXPIRED", "REMOVED"].includes(status));
    if (status !== "AVAILABLE") {
      const badge = node("span", label(status)); badge.className = "status-badge status-" + status.toLowerCase();
      row.append(badge);
    }
    const title = el.querySelector(".listing-open");
    if (title) title.disabled = status === "REMOVED";   // its pop-up would only say it is unavailable
  }

  window.addEventListener("marketplace-change", e => {
    const d = e.detail || {};
    if (openId && (!d.id || (d.id === openId && (!d.version || version == null || d.version > version)))) refresh();
  });
  document.addEventListener("DOMContentLoaded", () => {
    const id = Number(new URLSearchParams(location.search).get("listing"));
    if (Number.isSafeInteger(id) && id > 0) open(id,null);
  });
  return {open,save,label,signIn,heart,card,setCardStatus};
})();
