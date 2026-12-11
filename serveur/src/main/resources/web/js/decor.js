/* ==========================================================================
   RestoU Connect — Additive Visual Decoration (js/decor.js)
   Safe, offline-only, non-destructive enhancement
   ========================================================================== */
(function () {
  "use strict";

  const PLATES = [
    { src: "/assets/img/plat-1.jpg", alt: "Plateau repas avec plat chaud, salade et pain" },
    { src: "/assets/img/plat-2.jpg", alt: "Plateau repas avec spaghetti, accompagnements et dessert" },
    { src: "/assets/img/plat-3.jpg", alt: "Plateau repas avec salade de riz, pâtes et yaourt" },
    { src: "/assets/img/plat-4.jpg", alt: "Grand plat de pâtes au fromage, pommes de terre et poivrons" }
  ];

  function getDayOfYear() {
    const now = new Date();
    const todayUtc = Date.UTC(now.getFullYear(), now.getMonth(), now.getDate());
    const startUtc = Date.UTC(now.getFullYear(), 0, 0);
    return Math.floor((todayUtc - startUtc) / 86400000);
  }

  function createPlateElement(plate) {
    const wrap = document.createElement("div");
    wrap.className = "decor-plate-wrap is-loading";

    const img = document.createElement("img");
    img.className = "decor-plate-img";
    img.src = plate.src;
    img.alt = plate.alt;
    img.loading = "lazy";

    img.addEventListener("load", () => wrap.classList.remove("is-loading"));
    img.addEventListener("error", () => {
      wrap.classList.remove("is-loading");
      wrap.innerHTML =
        '<div class="decor-plate-fallback" title="Photo indisponible">' +
        '<svg width="32" height="32" aria-hidden="true"><use href="/assets/icons/icon-sprite.svg#menu"/></svg>' +
        "</div>";
    });

    const badge = document.createElement("span");
    badge.className = "decor-plate-badge";
    badge.textContent = "Menu du jour";

    wrap.appendChild(img);
    wrap.appendChild(badge);
    return wrap;
  }

  function decorateMenuContainer(containerId) {
    const container = document.getElementById(containerId);
    if (!container) return;

    const apply = () => {
      if (container.classList.contains("has-weekly-menu") || container.querySelector(".decor-menu-layout")) return;
      const layout = document.createElement("div");
      layout.className = "decor-menu-layout";

      const plate = PLATES[getDayOfYear() % PLATES.length];
      layout.appendChild(createPlateElement(plate));

      const textWrap = document.createElement("div");
      textWrap.className = "decor-menu-text";
      while (container.firstChild) {
        textWrap.appendChild(container.firstChild);
      }
      layout.appendChild(textWrap);

      container.replaceChildren(layout);
    };

    apply();

    const observer = new MutationObserver(() => {
      if (!container.classList.contains("has-weekly-menu") && !container.querySelector(".decor-menu-layout")) {
        apply();
      }
    });
    observer.observe(container, { childList: true });
  }

  function injectOverviewHero() {
    const overview = document.getElementById("page-overview");
    if (!overview) return;
    const heading = overview.querySelector(".page-heading");
    if (!heading) return;
    const h1 = heading.querySelector("h1");
    const sub = heading.querySelector("p.muted");
    if (h1) h1.textContent = "Bonjour ! 👋";
    if (sub) sub.textContent = "Bienvenue sur RestoU Connect · Restaurant Universitaire FST Sidi Bouzid";
  }

  function injectAboutBanner() {
    const aboutHero = document.querySelector("#page-about .about-hero");
    if (!aboutHero || aboutHero.querySelector(".decor-about-banner")) return;

    const banner = document.createElement("div");
    banner.className = "decor-about-banner";
    banner.innerHTML =
      '<img src="/assets/img/campus-banner.svg" alt="Illustration du campus FST Sidi Bouzid" loading="lazy">' +
      '<div class="decor-about-caption">Restaurant Universitaire - FST Sidi Bouzid</div>';
    aboutHero.insertBefore(banner, aboutHero.firstChild);
  }

  function syncPageBackground() {
    const active = document.querySelector(".page.active");
    if (active && active.id && active.id.startsWith("page-")) {
      document.body.setAttribute("data-decor-page", active.id.replace("page-", ""));
      return;
    }
    const hash = (window.location.hash || "#overview").replace("#", "");
    document.body.setAttribute("data-decor-page", hash || "overview");
  }

  document.addEventListener("DOMContentLoaded", () => {
    syncPageBackground();
    window.addEventListener("hashchange", syncPageBackground);
    document.querySelectorAll("[data-page], [data-page-link]").forEach((el) => {
      el.addEventListener("click", () => setTimeout(syncPageBackground, 0));
    });
    injectOverviewHero();
    injectAboutBanner();
    decorateMenuContainer("overview-menu");
    decorateMenuContainer("student-menu");
  });
})();

(function () {
  "use strict";

  const iconSvg = (paths, viewBox = "0 0 24 24") =>
    `<svg viewBox="${viewBox}" aria-hidden="true">${paths}</svg>`;

  function decorateStudentCard() {
    const heading = document.querySelector("#page-student .page-heading h1");
    if (heading && !heading.querySelector(".decor-student-cap")) {
      const cap = document.createElement("span");
      cap.className = "decor-student-cap";
      cap.setAttribute("aria-hidden", "true");
      cap.innerHTML = iconSvg('<path d="m2 9 10-5 10 5-10 5L2 9Z"/><path d="M6 11v5c3.5 2.5 8.5 2.5 12 0v-5M22 9v6"/>');
      heading.prepend(cap);
    }

    const identity = document.querySelector("#student-card .student-card-body > div:first-child");
    if (identity && !identity.querySelector(".decor-student-avatar")) {
      const avatar = document.createElement("img");
      avatar.className = "decor-student-avatar";
      avatar.src = "/assets/img/avatar-yosra.svg";
      avatar.alt = "Portrait illustré d'une étudiante";
      avatar.loading = "lazy";
      identity.prepend(avatar);
    }
  }

  function decorateOverview() {
    const menuCard = document.querySelector("#page-overview .menu-card");
    if (menuCard && !menuCard.querySelector(".decor-ticket-pill")) {
      const pill = document.createElement("span");
      pill.className = "decor-ticket-pill";
      pill.textContent = "0.200 DT / ticket";
      const link = menuCard.querySelector(".link-button");
      if (link) link.before(pill);
    }

    const turnstiles = document.getElementById("overview-turnstiles");
    const heading = document.querySelector("#page-overview .turnstile-summary .section-heading");
    if (!turnstiles || !heading) return;

    let status = heading.querySelector(".decor-turnstile-status");
    if (!status) {
      status = document.createElement("span");
      status.className = "decor-turnstile-status";
      heading.append(status);
    }
    const cards = [...turnstiles.querySelectorAll(".turn-card")];
    const offline = cards.filter(card => !card.classList.contains("online")).length;
    status.classList.toggle("offline", cards.length === 0 || offline > 0);
    status.textContent = cards.length > 0 && offline === 0
      ? "Fonctionnel"
      : offline === cards.length ? "Tourniquets hors ligne" : `${offline} hors ligne`;
  }

  function decorateSupervision() {
    const gauge = document.querySelector(".availability-gauge > svg");
    if (gauge && !gauge.querySelector("#decorAvailabilityGradient")) {
      const namespace = "http://www.w3.org/2000/svg";
      const defs = document.createElementNS(namespace, "defs");
      const gradient = document.createElementNS(namespace, "linearGradient");
      gradient.id = "decorAvailabilityGradient";
      gradient.setAttribute("x1", "0%");
      gradient.setAttribute("y1", "0%");
      gradient.setAttribute("x2", "100%");
      gradient.setAttribute("y2", "100%");
      const start = document.createElementNS(namespace, "stop");
      start.setAttribute("offset", "0%");
      start.setAttribute("stop-color", "#7c5cf5");
      const end = document.createElementNS(namespace, "stop");
      end.setAttribute("offset", "100%");
      end.setAttribute("stop-color", "#5de0aa");
      gradient.append(start, end);
      defs.append(gradient);
      gauge.prepend(defs);
    }

    const loadHead = document.querySelector("#page-loadtest .load-head");
    const loadCard = loadHead?.closest(".load-card");
    if (loadCard && !loadCard.querySelector(".decor-load-tabs")) {
      const tabs = document.createElement("div");
      tabs.className = "decor-load-tabs";
      tabs.setAttribute("aria-hidden", "true");
      ["Réseau", "Serveur", "Charge"].forEach(label => {
        const tab = document.createElement("span");
        tab.textContent = label;
        tabs.append(tab);
      });
      loadHead.after(tabs);
    }
  }

  function syncThemeIcon() {
    const use = document.querySelector("#theme-toggle .nav-icon use");
    if (!use) return;
    const theme = document.documentElement.dataset.theme;
    use.setAttribute("href", `/assets/icons/icon-sprite.svg#${theme === "dark" ? "sun" : "moon"}`);
  }

  function addRouteCrossfade() {
    document.querySelectorAll("[data-page], [data-page-link]").forEach(item => {
      item.addEventListener("click", () => {
        document.body.classList.add("decor-route-fade");
        window.setTimeout(() => {
          window.requestAnimationFrame(() => document.body.classList.remove("decor-route-fade"));
        }, 35);
      });
    });
  }

  document.addEventListener("DOMContentLoaded", () => {
    decorateStudentCard();
    decorateSupervision();
    decorateOverview();
    addRouteCrossfade();
    syncThemeIcon();

    const themeObserver = new MutationObserver(syncThemeIcon);
    themeObserver.observe(document.documentElement, {
      attributes: true,
      attributeFilter: ["data-theme"]
    });

    const turnstileList = document.getElementById("overview-turnstiles");
    if (turnstileList) {
      new MutationObserver(decorateOverview).observe(turnstileList, { childList: true, subtree: true });
    }
  });
})();
