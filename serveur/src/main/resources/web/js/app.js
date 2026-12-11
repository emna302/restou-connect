(() => {
    "use strict";

    const model = {
        state: null,
        analytics: null,
        metrics: null,
        currentCard: null,
        lastRequest: null,
        managerSubscribed: true,
        logsPaused: false,
        unread: new Set(readStoredAlerts()),
        charts: {},
        eventSource: null,
        weeklyMenu: [],
        selectedWeeklyDay: null,
        refreshing: false,
        loadPolling: null,
        progressPoints: []
    };

    const byId = id => document.getElementById(id);
    const money = value => `${Number(value || 0).toFixed(3)} DT`;
    const dateTime = value => value ? value.replace("T", " ") : "";
    const escapeText = value => String(value ?? "");
    const menuDayLabels = {
        MONDAY: "Lundi",
        TUESDAY: "Mardi",
        WEDNESDAY: "Mercredi",
        THURSDAY: "Jeudi",
        FRIDAY: "Vendredi",
        SATURDAY: "Samedi"
    };
    const selectedMenuImages = new Map();

    function defaultMenuPhoto() {
        const now = new Date();
        const dayOfYear = Math.floor((Date.UTC(now.getFullYear(), now.getMonth(), now.getDate())
            - Date.UTC(now.getFullYear(), 0, 0)) / 86400000);
        return `/assets/img/plat-${dayOfYear % 4 + 1}.jpg`;
    }

    function readStoredAlerts() {
        try {
            const value = JSON.parse(localStorage.getItem("restou-read-alerts") || "[]");
            return Array.isArray(value) ? value : [];
        } catch {
            return [];
        }
    }

    function toast(message, type = "success") {
        const node = document.createElement("div");
        node.className = `toast ${type}`;
        node.textContent = message;
        byId("toast-region").append(node);
        window.setTimeout(() => node.remove(), 4200);
    }

    async function api(url, options = {}, notify = true) {
        let response;
        try {
            response = await fetch(url, {
                ...options,
                headers: { ...(options.body ? { "Content-Type": "application/json" } : {}), ...options.headers }
            });
        } catch (error) {
            if (notify) toast(`Connexion impossible : ${error.message}`, "error");
            throw error;
        }
        let data;
        try {
            data = await response.json();
        } catch {
            const error = new Error("Réponse serveur illisible.");
            if (notify) toast(error.message, "error");
            throw error;
        }
        if (!response.ok) {
            const error = new Error(data.error || `Erreur HTTP ${response.status}`);
            error.status = response.status;
            error.data = data;
            if (notify) toast(error.message, "error");
            throw error;
        }
        return data;
    }

    async function withBusy(button, action, busyText = "En cours…") {
        if (!button || button.disabled) return;
        const original = button.textContent;
        button.disabled = true;
        button.textContent = busyText;
        try {
            await action();
        } finally {
            button.disabled = false;
            button.textContent = original;
        }
    }

    function feedback(id, message, type = "") {
        const element = byId(id);
        element.textContent = message;
        element.className = `feedback${type ? ` ${type}` : ""}`;
    }

    function updateCount(element, value, formatter = n => String(n)) {
        const target = Number(value) || 0;
        const start = Number(element.dataset.value || 0);
        element.dataset.value = String(target);
        const began = performance.now();
        const duration = 420;
        const tick = now => {
            const progress = Math.min(1, (now - began) / duration);
            const eased = 1 - (1 - progress) ** 3;
            element.textContent = formatter(start + (target - start) * eased);
            if (progress < 1) requestAnimationFrame(tick);
        };
        requestAnimationFrame(tick);
    }

    function activatePage(name) {
        document.querySelectorAll(".page").forEach(page => page.classList.toggle("active", page.id === `page-${name}`));
        document.querySelectorAll(".nav-item").forEach(item => item.classList.toggle("active", item.dataset.page === name));
        const title = document.querySelector(`.nav-item[data-page="${name}"]`);
        byId("page-title").textContent = title ? title.childNodes[title.childNodes.length - 1].textContent.trim() : "Vue globale";
        byId("sidebar").classList.remove("open");
        byId("sidebar-overlay").classList.remove("open");
        if (name === "student" && model.currentCard) renderStudentHistory(model.currentCard.idCarte);
        Object.values(model.charts).forEach(chart => chart.resize());
    }

    document.querySelectorAll(".nav-item").forEach(item => item.addEventListener("click", () => activatePage(item.dataset.page)));
    document.querySelectorAll("[data-page-link]").forEach(item => item.addEventListener("click", event => {
        event.preventDefault();
        activatePage(item.dataset.pageLink);
    }));

    function applyTheme(theme) {
        document.documentElement.dataset.theme = theme;
        localStorage.setItem("restou-theme", theme);
        byId("theme-label").textContent = theme === "dark" ? "Mode clair" : "Mode sombre";
        Object.values(model.charts).forEach(chart => updateChartTheme(chart));
    }
    applyTheme(localStorage.getItem("restou-theme") === "light" ? "light" : "dark");
    const toggleTheme = () => applyTheme(document.documentElement.dataset.theme === "dark" ? "light" : "dark");
    byId("theme-toggle").addEventListener("click", toggleTheme);
    byId("settings-theme-toggle").addEventListener("click", toggleTheme);
    byId("menu-toggle").addEventListener("click", () => {
        byId("sidebar").classList.add("open");
        byId("sidebar-overlay").classList.add("open");
    });
    byId("sidebar-overlay").addEventListener("click", () => {
        byId("sidebar").classList.remove("open");
        byId("sidebar-overlay").classList.remove("open");
    });

    const chartColors = () => {
        const css = getComputedStyle(document.documentElement);
        return {
            text: css.getPropertyValue("--muted").trim(),
            grid: css.getPropertyValue("--border").trim(),
            purple: css.getPropertyValue("--purple").trim(),
            fill: css.getPropertyValue("--purple").trim()
        };
    };

    function updateChartTheme(chart) {
        if (!chart) return;
        const colors = chartColors();
        chart.options.scales.x.ticks.color = colors.text;
        chart.options.scales.y.ticks.color = colors.text;
        chart.options.scales.x.grid.color = colors.grid;
        chart.options.scales.y.grid.color = colors.grid;
        chart.data.datasets.forEach(dataset => {
            dataset.borderColor = colors.purple;
            dataset.backgroundColor = dataset.fill ? `${colors.fill}26` : colors.purple;
        });
        chart.update("none");
    }

    function makeLineChart(canvasId, label, fill = true) {
        const context = byId(canvasId).getContext("2d");
        const colors = chartColors();
        return new Chart(context, {
            type: "line",
            data: { labels: [], datasets: [{ label, data: [], fill, borderColor: colors.purple, backgroundColor: `${colors.fill}26`, borderWidth: 2, pointRadius: 3, pointHoverRadius: 5, tension: .35 }] },
            options: {
                responsive: true, maintainAspectRatio: false, animation: { duration: 250 },
                plugins: { legend: { display: false }, tooltip: { mode: "index", intersect: false } },
                scales: {
                    x: { grid: { display: false, color: colors.grid }, ticks: { color: colors.text, maxRotation: 0, font: { size: 9 } } },
                    y: { beginAtZero: true, grid: { color: colors.grid }, ticks: { color: colors.text, font: { size: 9 }, callback: value => label === "Ventes (DT)" ? `${value} DT` : `${value} req` } }
                }
            }
        });
    }

    model.charts.overview = makeLineChart("overview-chart", "Ventes (DT)");
    model.charts.manager = makeLineChart("manager-chart", "Ventes (DT)");
    model.charts.load = makeLineChart("load-chart", "Requêtes terminées", false);

    function renderSalesChart(salesByDay = []) {
        const labels = salesByDay.map(day => new Date(`${day.date}T12:00:00`).toLocaleDateString("fr-FR", { weekday: "short", day: "2-digit" }));
        const values = salesByDay.map(day => Number(day.totalDt));
        for (const key of ["overview", "manager"]) {
            const chart = model.charts[key];
            chart.data.labels = labels;
            chart.data.datasets[0].data = values;
            chart.update();
        }
    }

    function createCell(row, value, className = "") {
        const cell = document.createElement("td");
        cell.textContent = escapeText(value);
        if (className) cell.className = className;
        row.append(cell);
        return cell;
    }

    function renderMenu(menu, targetId) {
        const target = byId(targetId);
        target.replaceChildren();
        const hasPublishedDishes = menu && [menu.entree, menu.platPrincipal, menu.dessert]
            .some(dish => String(dish || "").trim());
        if (!hasPublishedDishes) {
            const empty = document.createElement("p");
            empty.className = "empty-note";
            empty.textContent = "Aucun menu publié pour aujourd'hui.";
            target.append(empty);
            return;
        }
        const date = document.createElement("span");
        date.className = "menu-date-line";
        date.textContent = `Publié le ${menu.dateJour} · ${dateTime(menu.horodatagePublication)}`;
        target.append(date);
        [
            ["Entrée", menu.entree],
            ["Plat principal", menu.platPrincipal],
            ["Dessert", menu.dessert]
        ].forEach(([label, dish]) => {
            const line = document.createElement("div");
            line.className = "menu-dish";
            const bullet = document.createElement("i");
            bullet.className = "dish-bullet";
            const text = document.createElement("span");
            text.textContent = `${label} · ${dish || "Non renseigné"}`;
            line.append(bullet, text);
            target.append(line);
        });
    }

    function renderTurnstiles(turnstiles, targetId) {
        const target = byId(targetId);
        target.replaceChildren();
        (turnstiles || []).forEach(turnstile => {
            const card = document.createElement("div");
            card.className = `turn-card${turnstile.online ? " online" : ""}`;
            const top = document.createElement("div");
            top.className = "turn-card-top";
            const name = document.createElement("strong");
            name.textContent = turnstile.id;
            const status = document.createElement("span");
            status.className = `status-chip${turnstile.online ? " online" : ""}`;
            status.textContent = turnstile.online ? "En ligne" : "Hors ligne";
            top.append(name, status);
            const age = document.createElement("small");
            age.className = "turn-age";
            age.textContent = turnstile.ageMs < 0
                ? "Aucun heartbeat reçu"
                : `Dernier heartbeat · ${Math.floor(turnstile.ageMs / 1000)} s`;
            card.append(top, age);
            target.append(card);
        });
    }

    function formatEventTime(timestamp) {
        return timestamp ? timestamp.replace("T", " ").slice(0, 23) : "";
    }

    function renderActivity(events, targetId, maxItems = 8) {
        const target = byId(targetId);
        target.replaceChildren();
        const items = (events || []).slice(-maxItems).reverse();
        if (!items.length) {
            const empty = document.createElement("p");
            empty.className = "empty-note";
            empty.textContent = "Aucune activité enregistrée.";
            target.append(empty);
            return;
        }
        items.forEach(event => {
            const row = document.createElement("div");
            row.className = `activity-item ${event.level || "INFO"}`;
            const dot = document.createElement("i");
            dot.className = "activity-dot";
            const content = document.createElement("div");
            const message = document.createElement("p");
            message.textContent = event.message;
            const time = document.createElement("small");
            time.textContent = `${formatEventTime(event.timestamp)} · ${event.category}`;
            content.append(message, time);
            row.append(dot, content);
            target.append(row);
        });
    }

    function appendLog(event) {
        if (model.logsPaused) return;
        const box = byId("live-logs");
        const empty = box.querySelector(".empty-note");
        if (empty) empty.remove();
        const line = document.createElement("div");
        line.className = `log-line ${event.level || "INFO"}`;
        line.textContent = `[${formatEventTime(event.timestamp)}] [${event.category}] ${event.message}`;
        box.append(line);
        while (box.children.length > 150) box.firstElementChild.remove();
        box.scrollTop = box.scrollHeight;
    }

    function seedLogs(events) {
        const box = byId("live-logs");
        if (box.children.length) return;
        (events || []).slice(-80).forEach(event => {
            const line = document.createElement("div");
            line.className = `log-line ${event.level || "INFO"}`;
            line.textContent = `[${formatEventTime(event.timestamp)}] [${event.category}] ${event.message}`;
            box.append(line);
        });
        box.scrollTop = box.scrollHeight;
    }

    function renderAlerts(events) {
        const alerts = (events || []).filter(event => ["WARN", "ERROR", "ERR"].includes(event.level)
            || /ALERTE|HORS_LIGNE|SOLDE_FAIBLE/.test(event.category)).slice(-12).reverse();
        const list = byId("notification-list");
        list.replaceChildren();
        if (!alerts.length) {
            const empty = document.createElement("p");
            empty.className = "empty-note";
            empty.textContent = "Aucune alerte récente.";
            list.append(empty);
        }
        alerts.forEach(alert => {
            const item = document.createElement("div");
            item.className = `notification-item ${alert.level || "INFO"}`;
            const message = document.createElement("div");
            message.textContent = alert.message;
            const meta = document.createElement("small");
            meta.textContent = `${formatEventTime(alert.timestamp)} · ${alert.category}`;
            item.append(message, meta);
            list.append(item);
        });
        const unreadCount = alerts.filter(alert => !model.unread.has(String(alert.id))).length;
        byId("notification-count").textContent = unreadCount > 99 ? "99+" : String(unreadCount);
        byId("notification-count").classList.toggle("hidden", unreadCount === 0);
    }

    function recordUnread(event) {
        if (["WARN", "ERROR", "ERR"].includes(event.level) || /ALERTE|HORS_LIGNE|SOLDE_FAIBLE/.test(event.category)) {
            model.unread.delete(String(event.id));
            renderAlerts([...(model.state?.events || []), event]);
        }
    }

    function renderCards(cards) {
        const options = byId("student-card-options");
        options.replaceChildren();
        (cards || []).forEach(card => {
            const option = document.createElement("option");
            option.value = card.idCarte;
            option.label = card.nomEtudiant;
            options.append(option);
        });
        renderTable(cards || [], "manager-cards", 5, card => {
            const row = document.createElement("tr");
            createCell(row, card.idCarte);
            createCell(row, card.nomEtudiant);
            createCell(row, money(card.soldeDt));
            createCell(row, card.ticketsAchetesJour);
            createCell(row, card.ticketsDisponibles);
            return row;
        }, "Aucune carte enregistrée.");
        byId("manager-card-count").textContent = `${cards.length} carte${cards.length === 1 ? "" : "s"}`;
        if (model.currentCard) {
            const refreshed = cards.find(card => card.idCarte === model.currentCard.idCarte);
            if (refreshed) showStudentCard(refreshed);
        }
    }

    function renderTable(items, targetId, columns, createRow, emptyText) {
        const body = byId(targetId);
        body.replaceChildren();
        if (!items.length) {
            const row = document.createElement("tr");
            const cell = createCell(row, emptyText, "empty-note");
            cell.colSpan = columns;
            body.append(row);
            return;
        }
        items.forEach(item => body.append(createRow(item)));
    }

    function renderSalesRows(sales, cardId = "") {
        const selected = (sales || []).filter(sale => !cardId || sale.idCarte === cardId).slice().reverse();
        renderTable(selected, "student-history", 4, sale => {
            const row = document.createElement("tr");
            createCell(row, sale.idVente);
            createCell(row, formatEventTime(sale.horodatage));
            createCell(row, money(sale.montantDt));
            createCell(row, money(sale.soldeApresDt));
            return row;
        }, cardId ? "Aucun achat trouvé pour cette carte." : "Aucun achat enregistré.");
    }

    function renderStudentHistory(cardId) {
        renderSalesRows(model.state?.ventes || [], cardId);
    }

    function showStudentCard(card) {
        model.currentCard = card;
        byId("student-card-id").value = card.idCarte;
        byId("student-card-number").textContent = card.idCarte;
        byId("student-name").textContent = card.nomEtudiant;
        byId("student-balance").textContent = money(card.soldeDt);
        byId("student-tickets").textContent = `${card.ticketsAchetesJour} / ${card.lmax || model.state?.config?.lmax || "—"}`;
        byId("student-card-state").textContent = "Vérifiée";
        byId("student-card-state").className = "status-chip online";
        const threshold = model.state?.config?.seuilAlerteDt ?? Infinity;
        const warning = byId("student-warning");
        warning.classList.toggle("hidden", Number(card.soldeDt) >= threshold);
        warning.textContent = Number(card.soldeDt) < threshold
            ? `Solde faible : votre solde est inférieur au seuil S (${money(threshold)}).`
            : "";
        const qr = byId("student-qr");
        qr.replaceChildren();
        new QRCode(qr, { text: card.idCarte, width: 69, height: 69, colorDark: "#231a39", colorLight: "#ffffff", correctLevel: QRCode.CorrectLevel.M });
        byId("replay-ticket").disabled = !model.lastRequest;
        renderStudentHistory(card.idCarte);
    }

    function renderSettings(config) {
        const values = [
            ["Numéro de binôme", `n = ${config.binomeN}`],
            ["Variante", config.variant],
            ["Quota journalier Lmax", `${config.lmax} tickets / jour`],
            ["Seuil d'alerte S", money(config.seuilAlerteDt)],
            ["Prix d'un ticket", money(config.prixTicketDt)],
            ["TCP", `Port ${config.tcpPort}`],
            ["UDP", `Port ${config.udpPort}`],
            ["RMI", `Port ${config.rmiPort}`],
            ["gRPC", `Port ${config.grpcPort}`],
            ["HTTP dashboard", `Port ${config.webPort}`],
            ["Délai réseau simulé", `${config.simulatedDelayMs} ms`],
            ["Langue", "Français"]
        ];
        const grid = byId("settings-grid");
        grid.replaceChildren();
        values.forEach(([label, value]) => {
            const item = document.createElement("div");
            item.className = "setting-item";
            const caption = document.createElement("small");
            caption.textContent = label;
            const content = document.createElement("strong");
            content.textContent = value;
            item.append(caption, content);
            grid.append(item);
        });
        byId("ticket-price").textContent = money(config.prixTicketDt);
    }

    function renderManagerAlerts(alerts) {
        const target = byId("manager-alerts");
        target.replaceChildren();
        if (!alerts?.length) {
            const empty = document.createElement("p");
            empty.className = "empty-note";
            empty.textContent = "Aucune alerte RMI reçue.";
            target.append(empty);
            return;
        }
        alerts.forEach(alert => {
            const row = document.createElement("div");
            row.className = "activity-item WARN";
            const dot = document.createElement("i");
            dot.className = "activity-dot";
            const text = document.createElement("p");
            text.textContent = alert;
            row.append(dot, text);
            target.append(row);
        });
    }

    function setWeekPreview(day, source, blob = null, previewUrl = null) {
        const oldSelection = selectedMenuImages.get(day);
        if (oldSelection?.previewUrl) URL.revokeObjectURL(oldSelection.previewUrl);
        if (blob) selectedMenuImages.set(day, { blob, previewUrl });
        else selectedMenuImages.delete(day);

        const image = document.querySelector(`[data-week-preview="${day}"]`);
        const empty = document.querySelector(`[data-week-preview-empty="${day}"]`);
        image.classList.remove("visible");
        image.onload = null;
        image.onerror = null;
        if (!source) {
            image.removeAttribute("src");
            empty.textContent = "Aperçu du plat";
            return;
        }
        image.onerror = () => {
            image.onerror = null;
            image.src = "/assets/img/plat-1.svg";
            image.classList.add("visible");
        };
        image.onload = () => image.classList.add("visible");
        image.src = source || "";
        empty.textContent = source ? "Chargement de l'aperçu…" : "Aperçu du plat";
    }

    function renderWeeklyManager(days) {
        const entries = new Map((days || []).map(entry => [entry.day, entry]));
        const today = days?.find(entry => entry.today)?.day;
        if (!model.selectedWeeklyDay || !menuDayLabels[model.selectedWeeklyDay]) {
            model.selectedWeeklyDay = today || "MONDAY";
        }
        document.querySelectorAll("[data-week-day]").forEach(tab => {
            const selected = tab.dataset.weekDay === model.selectedWeeklyDay;
            tab.classList.toggle("active", selected);
            tab.classList.toggle("today", tab.dataset.weekDay === today);
            tab.setAttribute("aria-selected", String(selected));
        });
        document.querySelectorAll("[data-week-panel]").forEach(panel => {
            const day = panel.dataset.weekPanel;
            panel.classList.toggle("active", day === model.selectedWeeklyDay);
            if (panel.dataset.dirty === "true") return;
            const entry = entries.get(day);
            panel.querySelector(`[data-week-title="${day}"]`).value = entry?.title || "";
            panel.querySelector(`[data-week-description="${day}"]`).value = entry?.description || "";
            setWeekPreview(day, entry?.imageFile ? `/menu-images/${encodeURIComponent(entry.imageFile)}` : "");
        });
    }

    function renderWeeklyStudent(days) {
        const target = byId("student-week-menu");
        target.replaceChildren();
        const todayIndex = days.findIndex(entry => entry.today);
        days.forEach((entry, index) => {
            const hasMenu = Boolean(entry.title?.trim());
            const card = document.createElement("article");
            const isPast = !entry.today && (todayIndex < 0 || index < todayIndex);
            card.className = `weekly-student-card${entry.today ? " today" : ""}${isPast ? " past" : ""}`;

            const photo = document.createElement("div");
            photo.className = `weekly-student-photo${hasMenu ? "" : " placeholder"}`;
            const image = document.createElement("img");
            image.alt = hasMenu ? `Illustration du menu du ${menuDayLabels[entry.day]}` : "";
            image.src = hasMenu && entry.imageFile
                ? `/menu-images/${encodeURIComponent(entry.imageFile)}`
                : hasMenu ? defaultMenuPhoto() : "/assets/img/empty-state.svg";
            image.onerror = () => {
                image.onerror = null;
                image.src = hasMenu ? defaultMenuPhoto() : "/assets/img/empty-state.svg";
            };
            photo.append(image);
            if (entry.today) {
                const badge = document.createElement("span");
                badge.className = "weekly-today-badge";
                badge.textContent = "Aujourd'hui";
                photo.append(badge);
            }

            const info = document.createElement("div");
            info.className = "weekly-student-info";
            const day = document.createElement("span");
            day.className = "weekly-day-name";
            day.textContent = menuDayLabels[entry.day] || entry.day;
            const title = document.createElement("h3");
            title.textContent = hasMenu ? entry.title : "Menu bientôt disponible";
            info.append(day, title);
            if (hasMenu && entry.description) {
                const description = document.createElement("p");
                description.textContent = entry.description;
                info.append(description);
            } else if (!hasMenu) {
                const empty = document.createElement("p");
                empty.className = "weekly-empty";
                empty.textContent = "Le menu sera affiché ici.";
                info.append(empty);
            }
            card.append(photo, info);
            target.append(card);
        });
    }

    function renderWeeklyToday(days) {
        const today = days.find(entry => entry.today && entry.title?.trim());
        if (!today) {
            if (model.state) {
                renderMenu(model.state.menu, "overview-menu");
                renderMenu(model.state.menu, "student-menu");
            }
            byId("overview-menu").classList.remove("has-weekly-menu");
            byId("student-menu").classList.remove("has-weekly-menu");
            return;
        }
        const imageUrl = today.imageFile
            ? `/menu-images/${encodeURIComponent(today.imageFile)}`
            : defaultMenuPhoto();
        const makeTodayContent = (target, compact) => {
            target.classList.add("has-weekly-menu");
            target.replaceChildren();
            const image = document.createElement("img");
            image.src = imageUrl;
            image.alt = `Menu du jour : ${today.title}`;
            image.onerror = () => {
                image.onerror = null;
                image.src = defaultMenuPhoto();
            };
            const content = document.createElement("div");
            const title = document.createElement(compact ? "strong" : "h3");
            title.textContent = today.title;
            content.append(title);
            if (today.description) {
                const description = document.createElement("p");
                description.textContent = today.description;
                content.append(description);
            }
            if (!compact) {
                const date = document.createElement("small");
                date.textContent = "Menu du jour";
                content.prepend(date);
            }
            const wrapper = document.createElement("div");
            wrapper.className = compact ? "student-menu-entry" : "today-menu-entry";
            wrapper.append(image, content);
            target.append(wrapper);
        };
        makeTodayContent(byId("overview-menu"), false);
        makeTodayContent(byId("student-menu"), true);
    }

    async function refreshWeeklyMenu() {
        const data = await api("/api/menu/week", {}, false);
        model.weeklyMenu = Array.isArray(data.days) ? data.days : [];
        renderWeeklyManager(model.weeklyMenu);
        renderWeeklyStudent(model.weeklyMenu);
        renderWeeklyToday(model.weeklyMenu);
    }

    function renderDashboard(data) {
        model.state = data;
        model.managerSubscribed = data.managerSubscribed;
        const config = data.config;
        renderSettings(config);
        renderCards(data.cartes || []);
        renderMenu(data.menu, "overview-menu");
        renderMenu(data.menu, "student-menu");
        renderTurnstiles(data.turnstiles, "overview-turnstiles");
        renderTurnstiles(data.turnstiles, "turnstile-cards");
        renderActivity(data.events, "activity-feed");
        renderActivity(data.events?.filter(event => event.category === "TCP"), "passage-history", 10);
        renderManagerAlerts(data.managerAlerts);
        if (model.currentCard) renderStudentHistory(model.currentCard.idCarte);
        else renderSalesRows([], "CARTE_NON_SELECTIONNEE");
        renderSettings(config);
        if (model.weeklyMenu.length) renderWeeklyToday(model.weeklyMenu);
        byId("tcp-indicator").textContent = model.metrics?.services?.tcp ? "En ligne" : "Hors ligne";
        byId("tcp-indicator").classList.toggle("offline", !model.metrics?.services?.tcp);
        byId("udp-indicator").textContent = model.metrics?.services?.udp ? "En ligne" : "Hors ligne";
        byId("udp-indicator").classList.toggle("offline", !model.metrics?.services?.udp);
        byId("rmi-indicator").textContent = model.metrics?.services?.rmi ? "En ligne" : "Hors ligne";
        byId("rmi-indicator").classList.toggle("offline", !model.metrics?.services?.rmi);
        byId("grpc-indicator").textContent = model.metrics?.services?.grpc ? "En ligne" : "Hors ligne";
        byId("grpc-indicator").classList.toggle("offline", !model.metrics?.services?.grpc);
        byId("rmi-status").textContent = model.metrics?.services?.rmi ? "RMI · connecté" : "RMI · hors ligne";
        byId("rmi-status").classList.toggle("offline", !model.metrics?.services?.rmi);
        byId("toggle-alerts").textContent = model.managerSubscribed ? "Se désabonner" : "Se réabonner";
        const serverStatus = byId("server-status");
        serverStatus.classList.remove("offline");
        serverStatus.querySelector("span").textContent = "Serveur : En ligne";
        if (data.menu) byId("menu-date").textContent = new Date(`${data.menu.dateJour}T12:00:00`).toLocaleDateString("fr-FR", { day: "2-digit", month: "short" });
        updateCount(byId("stat-cards"), data.cartes?.length || 0);
        updateCount(byId("stat-tickets"), model.analytics?.ticketsSoldToday ?? data.ventes?.length ?? 0);
        updateCount(byId("stat-balance"), model.analytics?.totalBalanceDt ?? 0, number => `${number.toFixed(3)} DT`);
        updateCount(byId("stat-students"), model.analytics?.activeStudents ?? 0);
        seedLogs(data.events);
        renderAlerts(data.events);
    }

    async function refreshDashboard() {
        if (model.refreshing) return;
        model.refreshing = true;
        try {
            const [stateResult, analyticsResult, metricsResult] = await Promise.allSettled([
                api("/api/state", {}, false),
                api("/api/analytics", {}, false),
                api("/api/metrics", {}, false)
            ]);
            if (stateResult.status === "fulfilled") {
                model.state = stateResult.value;
            }
            if (analyticsResult.status === "fulfilled") model.analytics = analyticsResult.value;
            if (metricsResult.status === "fulfilled") model.metrics = metricsResult.value;
            if (stateResult.status === "fulfilled") {
                renderDashboard(model.state);
                if (model.analytics) {
                    updateCount(byId("stat-tickets"), model.analytics.ticketsSoldToday);
                    updateCount(byId("stat-balance"), model.analytics.totalBalanceDt, number => `${number.toFixed(3)} DT`);
                    updateCount(byId("stat-students"), model.analytics.activeStudents);
                    renderSalesChart(model.analytics.salesByDay);
                    renderSalesModal(model.analytics.salesByDay);
                    renderActivity(model.analytics.lastPassages, "passage-history", 10);
                }
                if (model.metrics) renderMetrics(model.metrics);
            } else {
                const status = byId("server-status");
                status.classList.add("offline");
                status.querySelector("span").textContent = "Serveur : Hors ligne";
            }
        } finally {
            model.refreshing = false;
        }
    }

    function renderMetrics(metrics) {
        const cpu = metrics.cpuPercent;
        byId("cpu-value").textContent = cpu == null ? "Indisponible" : `${Number(cpu).toFixed(1)} %`;
        byId("cpu-meter").style.width = `${Math.max(0, Math.min(100, Number(cpu) || 0))}%`;
        const used = Number(metrics.memoryUsedBytes);
        const maximum = Number(metrics.memoryMaxBytes);
        const memoryPercent = maximum ? used / maximum * 100 : 0;
        byId("memory-value").textContent = `${(used / 1024 / 1024).toFixed(0)} / ${(maximum / 1024 / 1024).toFixed(0)} Mo`;
        byId("memory-meter").style.width = `${Math.min(100, memoryPercent)}%`;
        byId("network-value").textContent = `${metrics.networkInterfacesUp} / ${metrics.networkInterfacesTotal}`;
        byId("availability-value").textContent = `${metrics.availabilityPercent}%`;
        const serviceNames = [["web", "HTTP"], ["grpc", "gRPC"], ["rmi", "RMI"], ["tcp", "TCP"], ["udp", "UDP"]];
        const list = byId("service-list");
        list.replaceChildren();
        serviceNames.forEach(([key, label]) => {
            const item = document.createElement("div");
            item.className = "service-item";
            const name = document.createElement("span");
            name.textContent = label;
            const state = document.createElement("b");
            state.className = metrics.services[key] ? "" : "offline";
            state.textContent = metrics.services[key] ? "En ligne" : "Hors ligne";
            item.append(name, state);
            list.append(item);
        });
    }

    function renderSalesModal(days = []) {
        const body = byId("sales-modal-body");
        body.replaceChildren();
        days.forEach(day => {
            const row = document.createElement("tr");
            createCell(row, new Date(`${day.date}T12:00:00`).toLocaleDateString("fr-FR", { weekday: "long", day: "2-digit", month: "short" }));
            createCell(row, day.count);
            createCell(row, money(day.totalDt));
            body.append(row);
        });
        const total = days.reduce((sum, day) => sum + Number(day.totalDt), 0);
        byId("sales-modal-summary").textContent = `Chiffre d'affaires observé depuis le démarrage du serveur : ${money(total)}. Les journées sans ventes sont à zéro.`;
    }

    async function refreshData(notify = false) {
        try {
            const data = await api("/api/state", {}, notify);
            model.state = data;
            renderDashboard(data);
        } catch { }
    }

    byId("notification-button").addEventListener("click", () => {
        const menu = byId("notification-menu");
        const opening = menu.classList.contains("hidden");
        menu.classList.toggle("hidden", !opening);
        byId("notification-button").setAttribute("aria-expanded", String(opening));
    });
    byId("mark-read").addEventListener("click", () => {
        (model.state?.events || []).forEach(event => model.unread.add(String(event.id)));
        localStorage.setItem("restou-read-alerts", JSON.stringify([...model.unread].slice(-150)));
        renderAlerts(model.state?.events || []);
    });

    byId("pause-logs").addEventListener("click", event => {
        model.logsPaused = !model.logsPaused;
        event.currentTarget.textContent = model.logsPaused ? "Reprendre" : "Pause";
        byId("sse-status").textContent = model.logsPaused ? "Flux en pause" : "Connexion en direct";
    });
    byId("clear-logs").addEventListener("click", () => {
        byId("live-logs").replaceChildren();
    });

    function connectSse() {
        const status = byId("sse-status");
        const source = new EventSource("/api/events");
        model.eventSource = source;
        source.onopen = () => {
            status.textContent = model.logsPaused ? "Flux en pause" : "Connexion en direct";
            status.classList.remove("reconnecting");
            refreshWeeklyMenu().catch(error => toast(error.message, "error"));
        };
        source.onmessage = event => {
            try {
                const data = JSON.parse(event.data);
                appendLog(data);
                recordUnread(data);
                if (model.state) {
                    model.state.events = [...(model.state.events || []).filter(item => item.id !== data.id), data].slice(-150);
                    renderActivity(model.state.events, "activity-feed");
                    renderAlerts(model.state.events);
                }
                if (data.category === "MENU" || data.category === "TCP" || data.category.startsWith("TOURNIQUET")) {
                    refreshData(false);
                }
            } catch (error) {
                toast(`Événement SSE invalide : ${error.message}`, "error");
            }
        };
        source.onerror = () => {
            status.textContent = "Reconnexion…";
            status.classList.add("reconnecting");
        };
        source.addEventListener("menu-week-updated", () => {
            refreshWeeklyMenu().catch(error => toast(error.message, "error"));
        });
    }

    function newRequestId() {
        if (crypto.randomUUID) return crypto.randomUUID();
        const bytes = crypto.getRandomValues(new Uint8Array(16));
        bytes[6] = (bytes[6] & 0x0f) | 0x40;
        bytes[8] = (bytes[8] & 0x3f) | 0x80;
        const hex = [...bytes].map(value => value.toString(16).padStart(2, "0")).join("");
        return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
    }

    byId("student-lookup").addEventListener("submit", async event => {
        event.preventDefault();
        const button = event.currentTarget.querySelector("button[type=submit]");
        await withBusy(button, async () => {
            try {
                const card = await api("/api/etudiant/solde", {
                    method: "POST",
                    body: JSON.stringify({ idCarte: byId("student-card-id").value.trim() })
                });
                showStudentCard(card);
                feedback("student-result", `Solde consulté via gRPC · ${card.ticketsAchetesJour}/${card.lmax} tickets utilisés aujourd'hui.`, "success");
                toast("Carte mise à jour.");
                await refreshData(false);
            } catch (error) {
                feedback("student-result", error.message, "error");
            }
        }, "Consultation…");
    });

    async function buyTicket(requestId) {
        const cardId = byId("student-card-id").value.trim();
        if (!cardId) {
            toast("Sélectionnez une carte avant d'acheter.", "error");
            return;
        }
        const result = await api("/api/etudiant/acheter", {
            method: "POST",
            body: JSON.stringify({ idCarte: cardId, requestId })
        });
        model.lastRequest = { cardId, requestId: result.requestId };
        byId("replay-ticket").disabled = false;
        byId("student-card-id").value = cardId;
        feedback("student-result", `${result.message}\nrequestId : ${result.requestId}\nDéjà traité : ${result.dejaTraite ? "oui (A5)" : "non"}`, "success");
        toast(result.dejaTraite ? "Rejeu reconnu : aucun second débit." : "Ticket acheté.");
        await refreshData(false);
        const card = model.state?.cartes?.find(item => item.idCarte === cardId);
        if (card) showStudentCard(card);
    }

    byId("student-buy").addEventListener("submit", async event => {
        event.preventDefault();
        const button = byId("buy-ticket");
        await withBusy(button, async () => {
            try {
                const requestId = newRequestId();
                await buyTicket(requestId);
            } catch (error) {
                feedback("student-result", error.message, "error");
            }
        }, "Achat en cours…");
    });
    byId("replay-ticket").addEventListener("click", async event => {
        await withBusy(event.currentTarget, async () => {
            try {
                if (!model.lastRequest) throw new Error("Aucun achat précédent à rejouer.");
                await buyTicket(model.lastRequest.requestId);
            } catch (error) {
                feedback("student-result", error.message, "error");
            }
        }, "Rejeu…");
    });
    byId("student-card-id").addEventListener("change", () => {
        const card = model.state?.cartes?.find(item => item.idCarte === byId("student-card-id").value.trim());
        if (card) showStudentCard(card);
    });

    const dialog = byId("manager-dialog");
    const modalForms = ["create-card-form", "recharge-form", "menu-form", "sales-modal"];
    const modalTitles = { create: "Créer une carte", recharge: "Recharger un solde", menu: "Publier le menu", sales: "Ventes des 7 derniers jours" };
    document.querySelectorAll("[data-manager-action]").forEach(button => button.addEventListener("click", () => {
        const action = button.dataset.managerAction;
        byId("modal-title").textContent = modalTitles[action];
        modalForms.forEach(id => byId(id).classList.toggle("hidden", id !== (action === "sales" ? "sales-modal" : {
            create: "create-card-form", recharge: "recharge-form", menu: "menu-form"
        }[action])));
        if (action === "menu" && model.state?.menu) {
            byId("menu-starter").value = model.state.menu.entree;
            byId("menu-main").value = model.state.menu.platPrincipal;
            byId("menu-dessert").value = model.state.menu.dessert;
        }
        dialog.showModal();
    }));
    byId("close-modal").addEventListener("click", () => dialog.close());
    dialog.addEventListener("click", event => {
        if (event.target === dialog) dialog.close();
    });

    byId("create-card-form").addEventListener("submit", async event => {
        event.preventDefault();
        const button = event.currentTarget.querySelector("button[type=submit]");
        await withBusy(button, async () => {
            try {
                await api("/api/gestionnaire/carte", {
                    method: "POST",
                    body: JSON.stringify({
                        idCarte: byId("new-card-id").value.trim(),
                        nomEtudiant: byId("new-card-name").value.trim(),
                        soldeInitialDt: byId("new-card-balance").value
                    })
                });
                toast("Carte créée et persistée.");
                dialog.close();
                event.currentTarget.reset();
                await refreshData(false);
            } catch { }
        }, "Création…");
    });

    byId("recharge-form").addEventListener("submit", async event => {
        event.preventDefault();
        const button = event.currentTarget.querySelector("button[type=submit]");
        await withBusy(button, async () => {
            try {
                await api("/api/gestionnaire/recharger", {
                    method: "POST",
                    body: JSON.stringify({
                        idCarte: byId("recharge-card-id").value.trim(),
                        montantDt: byId("recharge-amount").value
                    })
                });
                toast("Solde rechargé.");
                dialog.close();
                event.currentTarget.reset();
                await refreshData(false);
            } catch { }
        }, "Recharge…");
    });

    byId("menu-form").addEventListener("submit", async event => {
        event.preventDefault();
        const button = event.currentTarget.querySelector("button[type=submit]");
        await withBusy(button, async () => {
            try {
                await api("/api/gestionnaire/menu", {
                    method: "POST",
                    body: JSON.stringify({
                        entree: byId("menu-starter").value.trim(),
                        platPrincipal: byId("menu-main").value.trim(),
                        dessert: byId("menu-dessert").value.trim()
                    })
                });
                toast("Menu publié et diffusé aux abonnés.");
                dialog.close();
                await refreshData(false);
            } catch { }
        }, "Publication…");
    });

    function markWeeklyPanelDirty(day) {
        const panel = document.querySelector(`[data-week-panel="${day}"]`);
        if (panel) panel.dataset.dirty = "true";
    }

    function chooseWeeklyImage(day, blob) {
        const previewUrl = URL.createObjectURL(blob);
        setWeekPreview(day, previewUrl, blob, previewUrl);
        markWeeklyPanelDirty(day);
    }

    function validateWeeklyImage(file) {
        if (!file) return false;
        if (!["image/jpeg", "image/png", "image/webp"].includes(file.type)) {
            toast("Format refusé : choisissez une image JPG, PNG ou WebP.", "error");
            return false;
        }
        if (file.size > 2 * 1024 * 1024) {
            toast("L'image ne peut pas dépasser 2 Mo.", "error");
            return false;
        }
        return true;
    }

    document.querySelectorAll("[data-week-day]").forEach(tab => {
        tab.addEventListener("click", () => {
            model.selectedWeeklyDay = tab.dataset.weekDay;
            renderWeeklyManager(model.weeklyMenu);
        });
    });
    document.querySelectorAll("[data-week-title],[data-week-description]").forEach(field => {
        field.addEventListener("input", () => {
            const day = field.dataset.weekTitle || field.dataset.weekDescription;
            markWeeklyPanelDirty(day);
        });
    });
    document.querySelectorAll("[data-week-file]").forEach(input => {
        input.addEventListener("change", () => {
            const file = input.files?.[0];
            if (!file) return;
            if (!validateWeeklyImage(file)) {
                input.value = "";
                return;
            }
            chooseWeeklyImage(input.dataset.weekFile, file);
        });
    });
    document.querySelectorAll("[data-week-drop]").forEach(zone => {
        const day = zone.dataset.weekDrop;
        zone.addEventListener("dragover", event => {
            event.preventDefault();
            zone.classList.add("drag-over");
        });
        zone.addEventListener("dragleave", () => zone.classList.remove("drag-over"));
        zone.addEventListener("drop", event => {
            event.preventDefault();
            zone.classList.remove("drag-over");
            const file = event.dataTransfer?.files?.[0];
            if (!validateWeeklyImage(file)) return;
            const input = zone.querySelector(`[data-week-file="${day}"]`);
            if (input) input.value = "";
            chooseWeeklyImage(day, file);
        });
    });
    document.querySelectorAll("[data-week-gallery]").forEach(button => {
        button.addEventListener("click", async () => {
            const day = button.dataset.weekGallery;
            button.disabled = true;
            try {
                const response = await fetch(button.dataset.image);
                if (!response.ok) throw new Error("Illustration locale introuvable.");
                const blob = await response.blob();
                const input = document.querySelector(`[data-week-file="${day}"]`);
                if (input) input.value = "";
                chooseWeeklyImage(day, blob, button.dataset.image);
            } catch (error) {
                toast(error.message, "error");
            } finally {
                button.disabled = false;
            }
        });
    });

    function imageAsJpeg(blob) {
        return new Promise((resolve, reject) => {
            const localUrl = URL.createObjectURL(blob);
            const image = new Image();
            image.onload = () => {
                URL.revokeObjectURL(localUrl);
                const canvas = document.createElement("canvas");
                canvas.width = image.naturalWidth || 640;
                canvas.height = image.naturalHeight || 400;
                canvas.getContext("2d").drawImage(image, 0, 0);
                canvas.toBlob(result => result
                    ? resolve(result)
                    : reject(new Error("Impossible de préparer l'illustration choisie.")), "image/jpeg", 0.88);
            };
            image.onerror = () => {
                URL.revokeObjectURL(localUrl);
                reject(new Error("Impossible de lire l'image choisie."));
            };
            image.src = localUrl;
        });
    }

    function blobAsDataUrl(blob) {
        return new Promise((resolve, reject) => {
            const reader = new FileReader();
            reader.onload = () => resolve(String(reader.result));
            reader.onerror = () => reject(new Error("Impossible de lire le fichier image."));
            reader.readAsDataURL(blob);
        });
    }

    document.querySelectorAll("[data-week-save]").forEach(button => {
        button.addEventListener("click", async () => {
            const day = button.dataset.weekSave;
            const panel = document.querySelector(`[data-week-panel="${day}"]`);
            const title = panel.querySelector(`[data-week-title="${day}"]`).value.trim();
            const description = panel.querySelector(`[data-week-description="${day}"]`).value.trim();
            if (!title) {
                toast("Le titre du menu est obligatoire.", "error");
                panel.querySelector(`[data-week-title="${day}"]`).focus();
                return;
            }
            await withBusy(button, async () => {
                try {
                    await api(`/api/menu/week/${day}`, {
                        method: "PUT",
                        body: JSON.stringify({ title, description })
                    }, false);
                    const selected = selectedMenuImages.get(day);
                    if (selected) {
                        let imageBlob = selected.blob;
                        if (!["image/jpeg", "image/png", "image/webp"].includes(imageBlob.type)) {
                            imageBlob = await imageAsJpeg(imageBlob);
                        }
                        if (imageBlob.size > 2 * 1024 * 1024) {
                            throw new Error("L'image préparée dépasse la limite de 2 Mo.");
                        }
                        const dataUrl = await blobAsDataUrl(imageBlob);
                        await api(`/api/menu/week/${day}/image`, {
                            method: "POST",
                            body: JSON.stringify({
                                contentType: imageBlob.type,
                                data: dataUrl.split(",")[1]
                            })
                        }, false);
                        if (selected.previewUrl) URL.revokeObjectURL(selected.previewUrl);
                        selectedMenuImages.delete(day);
                    }
                    panel.dataset.dirty = "false";
                    await refreshWeeklyMenu();
                    toast(`Menu du ${menuDayLabels[day]} enregistré.`);
                } catch (error) {
                    toast(error.message, "error");
                }
            }, "Enregistrement…");
        });
    });

    document.querySelectorAll("[data-week-clear]").forEach(button => {
        button.addEventListener("click", async () => {
            const day = button.dataset.weekClear;
            await withBusy(button, async () => {
                try {
                    await api(`/api/menu/week/${day}`, { method: "DELETE" }, false);
                    const panel = document.querySelector(`[data-week-panel="${day}"]`);
                    panel.querySelector(`[data-week-title="${day}"]`).value = "";
                    panel.querySelector(`[data-week-description="${day}"]`).value = "";
                    panel.dataset.dirty = "false";
                    setWeekPreview(day, "");
                    await refreshWeeklyMenu();
                    toast(`Menu du ${menuDayLabels[day]} effacé.`);
                } catch (error) {
                    toast(error.message, "error");
                }
            }, "Effacement…");
        });
    });

    byId("toggle-alerts").addEventListener("click", async event => {
        await withBusy(event.currentTarget, async () => {
            try {
                const result = await api("/api/gestionnaire/alertes", {
                    method: "POST",
                    body: JSON.stringify({ subscribe: !model.managerSubscribed })
                });
                model.managerSubscribed = result.managerSubscribed;
                byId("toggle-alerts").textContent = model.managerSubscribed ? "Se désabonner" : "Se réabonner";
                toast(model.managerSubscribed ? "Abonnement aux alertes RMI actif." : "Abonnement aux alertes RMI suspendu.");
            } catch { }
        }, "Mise à jour…");
    });

    async function sendPassage(command) {
        const result = await api("/api/tourniquet/passage", {
            method: "POST",
            body: JSON.stringify(command ? { command } : { idCarte: byId("turnstile-card-id").value.trim() })
        });
        feedback("turnstile-result", `Envoyé : ${result.sent}\nRéponse TCP : ${result.response}`, result.ok ? "success" : "error");
        if (!result.ok) toast(result.response || "Passage refusé.", "error");
        else toast("Passage autorisé.");
        await refreshData(false);
    }
    byId("turnstile-form").addEventListener("submit", async event => {
        event.preventDefault();
        const button = event.currentTarget.querySelector("button[type=submit]");
        await withBusy(button, async () => {
            try {
                const raw = byId("turnstile-command").value.trim();
                await sendPassage(raw || "");
            } catch (error) {
                feedback("turnstile-result", error.message, "error");
            }
        }, "Envoi TCP…");
    });
    byId("invalid-command").addEventListener("click", async event => {
        await withBusy(event.currentTarget, async () => {
            try {
                await sendPassage("PING");
            } catch (error) {
                feedback("turnstile-result", error.message, "error");
            }
        }, "Envoi…");
    });

    function updateLoadProgress(progress) {
        const percent = Math.max(0, Math.min(100, progress / 5));
        byId("load-progress").style.width = `${percent}%`;
        byId("load-percent").textContent = `${Math.floor(percent)}%`;
        byId("load-status").textContent = progress < 500 ? `${progress} / 500 requêtes traitées` : "Calcul des résultats…";
        model.progressPoints.push({ x: progress, y: progress });
        if (model.progressPoints.length > 30) model.progressPoints.shift();
        model.charts.load.data.labels = model.progressPoints.map((_, index) => index + 1);
        model.charts.load.data.datasets[0].data = model.progressPoints.map(point => point.y);
        model.charts.load.update("none");
    }

    function renderLoadResult(result) {
        const values = [
            ["Requêtes", result.totalRequests],
            ["Achats réussis", result.succeeded],
            ["Rejets Lmax", result.rejected],
            ["Rejeux A5", result.deduplicatedReplays],
            ["Débit", `${Number(result.throughputReqPerSec).toFixed(1)} req/s`],
            ["Latence moyenne", `${Number(result.avgLatencyMs).toFixed(2)} ms`],
            ["Latence p95", `${Number(result.p95LatencyMs).toFixed(2)} ms`],
            ["Erreurs transport", result.errors]
        ];
        const target = byId("load-results");
        target.replaceChildren();
        values.forEach(([label, value]) => {
            const item = document.createElement("div");
            item.className = "result-metric";
            const caption = document.createElement("small");
            caption.textContent = label;
            const number = document.createElement("strong");
            number.textContent = value;
            item.append(caption, number);
            target.append(item);
        });
        feedback("load-consistency", `Cohérence comptable : ${result.consistencyOk ? "OK" : "KO"}\n${result.consistencyDetails}`, result.consistencyOk ? "success" : "error");
        byId("load-status").textContent = "Test terminé";
        updateLoadProgress(500);
        byId("run-loadtest").disabled = false;
    }

    async function pollLoadStatus() {
        try {
            const status = await api("/api/loadtest/status", {}, false);
            updateLoadProgress(status.progress);
            if (status.running) {
                byId("run-loadtest").disabled = true;
                if (!model.loadPolling) model.loadPolling = window.setInterval(pollLoadStatus, 500);
            } else {
                if (model.loadPolling) window.clearInterval(model.loadPolling);
                model.loadPolling = null;
                byId("run-loadtest").disabled = false;
                if (status.result) renderLoadResult(status.result);
                else if (status.error) {
                    byId("load-status").textContent = "Échec du test";
                    feedback("load-consistency", status.error, "error");
                } else if (status.progress === 0) byId("load-status").textContent = "Prêt à lancer";
            }
        } catch { }
    }

    byId("run-loadtest").addEventListener("click", async event => {
        const button = event.currentTarget;
        await withBusy(button, async () => {
            try {
                model.progressPoints = [];
                model.charts.load.data.labels = [];
                model.charts.load.data.datasets[0].data = [];
                model.charts.load.update();
                byId("load-results").replaceChildren();
                feedback("load-consistency", "");
                updateLoadProgress(0);
                await api("/api/loadtest/start", { method: "POST", body: "{}" });
                toast("Test de charge lancé.");
                await pollLoadStatus();
            } catch { }
        }, "Démarrage…");
        if (model.loadPolling) button.disabled = true;
    });

    async function initialize() {
        await refreshDashboard();
        await refreshWeeklyMenu().catch(error => toast(error.message, "error"));
        connectSse();
        pollLoadStatus();
        window.setInterval(() => refreshDashboard().catch(error => toast(error.message, "error")), 5000);
    }
    initialize().catch(error => toast(error.message, "error"));
})();
