/*
 * review.js: the Review page (section 13, Submitting a review).
 *
 *   review.html?listing=42   the buyer of listing 42 rates the seller once: 1 to 5 stars (required),
 *                            a comment of up to 500 characters (optional), and "Post anonymously".
 *
 * GET api/reviews?listingId=N says what is being reviewed; POST api/reviews saves it.
 * Submit stays disabled until a star is chosen. User text is shown with textContent only.
 */
(() => {
  const MAX = 500;
  const form = document.getElementById("review-form");
  const submit = document.getElementById("review-submit");
  const comment = document.getElementById("comment");
  const counter = document.getElementById("comment-counter");

  function message(text, linkText, href) {
    document.getElementById("review-loading").hidden = true;
    form.hidden = true;
    document.getElementById("review-message-text").textContent = text;
    const link = document.getElementById("review-message-link");
    link.textContent = linkText || "Back to Browse";
    link.href = href || Nav.PAGES.browse;
    document.getElementById("review-message").hidden = false;
  }

  function chosenStars() {
    const picked = form.querySelector('input[name="stars"]:checked');
    return picked ? Number(picked.value) : null;
  }

  function update() {
    const length = comment.value.length;
    counter.textContent = length + "/" + MAX;
    counter.classList.toggle("counter-over", length > MAX);
    submit.disabled = !chosenStars() || length > MAX;
  }

  async function load() {
    const me = await Nav.ready;
    const id = Number(new URLSearchParams(location.search).get("listing"));
    if (!Number.isSafeInteger(id) || id <= 0) { message("This sale could not be found."); return; }
    if (!me) {
      location.replace(Nav.PAGES.login + "?next=" + encodeURIComponent("review.html?listing=" + id));
      return;
    }

    let target;
    try {
      target = await Api.get("api/reviews?listingId=" + id, { silent: true });
    } catch (err) {
      message(err.message);
      return;
    }
    const sellerPage = Nav.PAGES.profile + "?id=" + target.sellerId;
    if (target.alreadyReviewed) {
      message("You've already reviewed this sale.", "See " + target.sellerName + "'s profile", sellerPage);
      return;
    }

    document.getElementById("review-intro").textContent =
      "How was buying \"" + target.title + "\" from " + target.sellerName + "?";
    document.getElementById("review-loading").hidden = true;
    form.hidden = false;
    form.addEventListener("input", update);
    form.addEventListener("submit", async (e) => {
      e.preventDefault();
      if (submit.disabled) return;
      submit.disabled = true;
      Api.clearFormErrors(form);
      try {
        await Api.post("api/reviews", {
          listingId: id, stars: chosenStars(), comment: comment.value,
          anonymous: document.getElementById("anonymous").checked,
        }, { silent: true });
        Toast.flash("Thanks! Your review was posted.");
        location.href = sellerPage;
      } catch (err) {
        if (err.status === 409 && err.message.startsWith("You've already")) {
          message(err.message, "See " + target.sellerName + "'s profile", sellerPage);
          return;
        }
        Api.showFormErrors(form, err);
        Toast.error(err.message);
        update();
      }
    });
    update();
  }

  document.addEventListener("DOMContentLoaded", load);
})();
