/*
 * saved.js: the Saved page (section 10). GET api/saved answers {cards}, most recently saved first.
 * Sold listings are greyed out with a Sold badge; Inactive, Expired and removed ones say "No longer available".
 * Unsaving removes the card. The list reloads when a listing changes (marketplace-change from nav.js).
 */
(() => {
  const cards = document.querySelector("#cards");
  const summary = document.querySelector("#summary");
  const retry = document.querySelector("#retry");
  let request = 0, refreshTimer;

  function count() {
    const n = cards.childElementCount;
    summary.textContent = n ? n + (n === 1 ? " saved listing" : " saved listings")
        : "Nothing saved yet. Tap ♡ Save on a listing to keep it here.";
  }

  async function load() {
    const ticket = ++request;
    retry.hidden = true;
    const me = await Nav.ready;
    if (!me) {
      location.replace(Nav.PAGES.login + "?next=" + encodeURIComponent(Nav.PAGES.saved));
      return;
    }
    if (!me.can?.SAVE) {
      summary.textContent = "Verify your USC email to save listings.";
      return;
    }
    try {
      const result = await Api.get("api/saved", { silent: true });
      if (ticket !== request) return;
      cards.replaceChildren(...result.cards.map((l) => {
        const card = ListingPopup.card(l, me, (changed) => {
          if (!changed.isSaved) { card.remove(); count(); }
        });
        return card;
      }));
      count();
    } catch (err) {
      if (ticket !== request) return;
      summary.textContent = err.message;
      retry.hidden = false;
    }
  }

  retry.onclick = load;
  window.addEventListener("marketplace-change", () => {
    clearTimeout(refreshTimer); refreshTimer = setTimeout(load, 80);
  });
  load();
})();
