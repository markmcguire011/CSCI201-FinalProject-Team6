/*
 * profile.js: the Profile page (section 6, Viewing a profile).
 *
 *   profile.html?id=42   anyone can view user 42's profile
 *   profile.html         the logged-in user's own profile; a guest is sent to the login page
 *
 * GET api/profile?id=N answers {userId, fullName, accountType, joinMonth, bio?, photoUrl?, owner, email?, listings}.
 * Keys whose value is null are left out, so a missing bio or photoUrl means there is none.
 * GET api/reviews?userId=N answers {rating: {average?, count, display}, reviews: [...]} (section 13), newest first.
 * Anonymous reviews have no reviewerId and show "Anonymous USC buyer" with no link.
 * All user text is added with textContent, never innerHTML, so it shows exactly as typed.
 */
(() => {
  const STATUS_LABELS = { PENDING: "Pending", SOLD: "Sold", INACTIVE: "Inactive", EXPIRED: "Expired" };
  const EDITABLE = ["AVAILABLE", "INACTIVE"];
  const LISTING_FORM = "listing-form.html";
  const EDIT_PROFILE = "edit-profile.html";

  function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined) node.textContent = text;
    return node;
  }

  /** "Maya Chen" becomes "MC", the same rule as User.getInitials on the server. */
  function initials(name) {
    return (name || "").trim().split(/\s+/).filter(Boolean).slice(0, 2)
      .map((part) => part.charAt(0).toUpperCase()).join("");
  }

  /** Fills box with the photo, or with a circle of initials when there is no photo. */
  function showAvatar(box, photoUrl, name) {
    box.textContent = "";
    if (photoUrl) {
      const img = el("img");
      img.src = photoUrl;
      img.alt = name ? name + "'s photo" : "Profile photo";
      box.appendChild(img);
      box.classList.remove("profile-initials");
    } else {
      box.textContent = initials(name);
      box.classList.add("profile-initials");
      box.setAttribute("aria-hidden", "true");
    }
  }

  function price(amount) {
    return "$" + Number(amount).toLocaleString("en-US");
  }

  /** savedIds: the viewer's saved listings, for the hearts on someone else's profile. */
  function listingCard(listing, owner, me, savedIds) {
    const item = el("li", "card profile-card");

    if (listing.coverUrl) {
      const img = el("img");
      img.src = listing.coverUrl;
      img.alt = "";
      img.loading = "lazy";
      item.appendChild(img);
    } else {
      item.appendChild(el("div", "card-placeholder", "No photo"));
    }

    const body = el("div", "card-body");
    const open = el("button", "listing-open", listing.title);
    open.onclick = () => ListingPopup.open(listing.id, open);
    body.appendChild(open);
    if (listing.status === "SOLD") item.classList.add("sold");
    const priceRow = el("p", "card-price-row");
    priceRow.appendChild(el("span", "card-price", price(listing.price)));
    if (STATUS_LABELS[listing.status]) {
      priceRow.appendChild(el("span", "status-badge status-" + listing.status.toLowerCase(), STATUS_LABELS[listing.status]));
    }
    body.appendChild(priceRow);
    body.appendChild(el("p", "card-meta", listing.category || ""));

    if (owner && EDITABLE.includes(listing.status)) {
      const edit = el("a", "card-edit", "Edit");
      edit.href = LISTING_FORM + "?id=" + encodeURIComponent(listing.id);
      edit.dataset.requires = "EDIT_OWN";
      edit.setAttribute("aria-label", "Edit " + listing.title);
      body.appendChild(edit);
    }
    if (!owner) {
      body.appendChild(ListingPopup.heart({ listingId: listing.id, title: listing.title, isSaved: savedIds.has(listing.id) }, me));
    }
    item.appendChild(body);

    return item;
  }

  /** "★★★★☆" for 4 stars. */
  function starText(stars) {
    return "★★★★★".slice(0, stars) + "☆☆☆☆☆".slice(0, 5 - stars);
  }

  function reviewCard(review, me) {
    const item = el("li", "review-card");
    const head = el("p", "review-head");
    const stars = el("span", "stars", starText(review.stars));
    stars.setAttribute("aria-label", review.stars + (review.stars === 1 ? " star" : " stars"));
    head.appendChild(stars);
    if (review.reviewerId) {
      const who = el("a", null, review.reviewerName);
      who.href = Nav.PAGES.profile + "?id=" + encodeURIComponent(review.reviewerId);
      head.appendChild(who);
    } else {
      head.appendChild(el("span", null, review.reviewerName));
    }
    item.appendChild(head);

    const date = new Date(review.createdAt);
    const when = isNaN(date) ? "" : date.toLocaleDateString([], { month: "short", day: "numeric", year: "numeric" });
    item.appendChild(el("p", "review-meta", [review.listingTitle ? "Bought \u201c" + review.listingTitle + "\u201d" : null, when]
      .filter(Boolean).join(" · ")));
    if (review.comment) item.appendChild(el("p", "review-comment", review.comment));

    // Administrators can remove a review; the reviewer is told the reason.
    if (me && me.role === "ADMIN") {
      const remove = el("button", "btn btn-danger", "Remove review");
      remove.type = "button";
      remove.addEventListener("click", () => removeReview(review, remove));
      item.appendChild(remove);
    }
    return item;
  }

  async function removeReview(review, button) {
    const reason = window.prompt("Why are you removing this review? The reviewer will see this reason.");
    if (reason === null) return;
    if (!reason.trim()) { Toast.error("Give a reason for removing the review."); return; }
    button.disabled = true;
    try {
      await Api.post("api/admin/reviews/" + review.id + "/delete", { reason: reason.trim() });
      Toast.success("Review removed. The reviewer was notified.");
      load();
    } catch (err) {
      button.disabled = false;   // api.js already showed the message
    }
  }

  function renderReviews(data, me) {
    const rating = document.getElementById("profile-rating");
    rating.textContent = "";
    if (data.rating.average != null) {
      const stars = el("span", "stars", starText(Math.round(data.rating.average)));
      stars.setAttribute("aria-hidden", "true");
      rating.append(stars, " ");
    }
    rating.append(data.rating.display);

    const list = document.getElementById("reviews");
    list.textContent = "";
    data.reviews.forEach((review) => list.appendChild(reviewCard(review, me)));
    document.getElementById("reviews-empty").hidden = data.reviews.length > 0;
  }

  function render(profile, me, savedIds) {
    document.title = profile.fullName + " · USC Marketplace";
    showAvatar(document.getElementById("profile-photo"), profile.photoUrl, profile.fullName);
    document.getElementById("profile-name").textContent = profile.fullName;
    document.getElementById("profile-meta").textContent =
      [profile.accountType, profile.joinMonth ? "Joined " + profile.joinMonth : null].filter(Boolean).join(" · ");

    const bio = document.getElementById("profile-bio");
    bio.textContent = profile.bio || "";
    bio.hidden = !profile.bio;

    const actions = document.getElementById("profile-actions");
    actions.textContent = "";
    if (profile.owner) {
      const edit = el("a", "btn btn-secondary", "Edit Profile");
      edit.href = EDIT_PROFILE;
      edit.dataset.requires = "EDIT_OWN";
      actions.appendChild(edit);
    } else {
      // Guests see "Log in to continue" instead (access.js).
      const report = el("button", "btn btn-danger", "Report user");
      report.type = "button";
      report.dataset.requires = "REPORT";
      report.addEventListener("click", () => ReportDialog.open("USER", profile.userId, profile.fullName));
      actions.appendChild(report);
    }

    const list = document.getElementById("listings");
    list.textContent = "";
    const listings = profile.listings || [];
    listings.forEach((listing) => list.appendChild(listingCard(listing, profile.owner, me, savedIds)));
    document.getElementById("listings-empty").hidden = listings.length > 0;

    document.getElementById("profile-loading").hidden = true;
    document.getElementById("profile").hidden = false;
    // The buttons were added after access.js checked the page, so check them now.
    Access.guardAll(document.getElementById("profile"));
  }

  function showMissing() {
    document.getElementById("profile-loading").hidden = true;
    document.getElementById("profile").hidden = true;
    document.getElementById("back-to-browse").href = Nav.PAGES.browse;
    document.getElementById("profile-missing").hidden = false;
  }

  async function load() {
    const me = await Nav.ready;
    const params = new URLSearchParams(location.search);
    let id = params.get("id");
    if (id === null) {
      if (!me) {
        location.replace(Nav.PAGES.login + "?next=" + encodeURIComponent(Nav.PAGES.profile));
        return;
      }
      id = String(me.id);
    }

    try {
      // ponytail: the whole Saved list just for the hearts' state; a per-profile saved flag if it ever gets large.
      const [profile, saved, reviews] = await Promise.all([
        Api.get("api/profile?id=" + encodeURIComponent(id), { silent: true }),
        me?.can?.SAVE && String(me.id) !== id ? Api.get("api/saved", { silent: true }).catch(() => ({ cards: [] })) : { cards: [] },
        Api.get("api/reviews?userId=" + encodeURIComponent(id), { silent: true })
          .catch(() => ({ rating: { count: 0, display: "No reviews yet" }, reviews: [] })),
      ]);
      render(profile, me, new Set(saved.cards.map((c) => c.listingId)));
      renderReviews(reviews, me);
    } catch (err) {
      if (err.status === 404) {
        showMissing();
      } else {
        document.getElementById("profile-loading").textContent = err.message;
        Toast.error(err.message);
      }
    }
  }

  window.addEventListener("marketplace-change", load);
  document.addEventListener("DOMContentLoaded", load);
})();
