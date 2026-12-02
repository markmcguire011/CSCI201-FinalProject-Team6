/*
 * browse.js: the Browse page (sections 9 and 14).
 *
 * Live updates (events from nav.js): a new listing reloads the feed so it appears at the top, with a Live notice
 * naming it ("Jordan just listed Bose QC45 headphones · $140"); a status change updates that card's badge in
 * place and greys it out; anything else reloads the current page of results.
 */
(() => {
  const form = document.querySelector("#search");
  const cards = document.querySelector("#cards");
  const summary = document.querySelector("#summary");
  const prev = document.querySelector("#prev"), next = document.querySelector("#next");
  const retry = document.querySelector("#retry");
  let request = 0, refreshTimer;
  const params = () => new URLSearchParams(location.search);

  function restore() {
    const query = params();
    for (const input of form.elements) {
      if (!input.name) continue;
      if (input.type === "checkbox") input.checked = query.get(input.name) === "true";
      else input.value = query.get(input.name) || (input.name === "sort" ? "newest" : "");
    }
  }

  function submit(page) {
    if (!form.reportValidity()) return;
    const query = new URLSearchParams(new FormData(form));
    for (const [key, val] of [...query]) if (!val) query.delete(key);
    query.set("page", page);
    history.pushState(null, "", "?" + query);
    load();
  }

  async function load() {
    const ticket = ++request;
    retry.hidden = true;
    Api.clearFormErrors(form);
    const query = params(); query.delete("listing");
    try {
      const [result, me] = await Promise.all([Api.get("api/listings?" + query, {silent:true}), Nav.ready]);
      if (ticket !== request) return;
      cards.replaceChildren(...result.cards.map(row => ListingPopup.card(row, me)));
      summary.textContent = result.totalCount ? result.totalCount + " listings · Page " + result.pageNumber :
          "No results. Try a different keyword or clear the price range.";
      prev.disabled = result.pageNumber <= 1; next.disabled = !result.hasNextPage;
      prev.onclick = () => submit(result.pageNumber - 1); next.onclick = () => submit(result.pageNumber + 1);
      const url = new URL(location.href);
      if (url.searchParams.has("page")) {
        url.searchParams.set("page", result.pageNumber); history.replaceState(null, "", url);
      }
    } catch (err) {
      if (ticket !== request) return;
      Api.showFormErrors(form, err); retry.hidden = false;
    }
  }

  form.onsubmit = e => { e.preventDefault(); submit(1); };
  form.onchange = e => { if (e.target.name !== "keyword") submit(1); };
  document.querySelector("#clear").onclick = () => {
    for (const input of form.querySelectorAll("details [name]")) {
      if (input.type === "checkbox") input.checked = false; else input.value = "";
    }
    submit(1);
  };
  retry.onclick = load;
  window.addEventListener("popstate", () => { restore(); load(); });
  function reload() {
    clearTimeout(refreshTimer); refreshTimer = setTimeout(load, 80);
  }

  window.addEventListener("marketplace-change", async (e) => {
    const d = e.detail || {};
    if (d.type === "listing.status" && d.status) {
      const shown = cards.querySelectorAll('[data-listing-id="' + Number(d.id) + '"]');
      shown.forEach(card => ListingPopup.setCardStatus(card, d.status));
      return;   // in place: the feed does not move under the user
    }
    if (d.type === "listing.created" && d.title) {
      const me = await Nav.ready;
      if (!me || me.id !== d.sellerId) {
        const price = "$" + Number(d.price).toLocaleString("en-US");
        Toast.show((d.sellerFirstName || "Someone") + " just listed " + d.title + " · " + price, "live");
      }
    }
    reload();
  });
  restore(); load();
})();
