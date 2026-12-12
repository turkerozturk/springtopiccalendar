(() => {
    const table = document.getElementById("pivot-table");
    const controls = document.getElementById("tracker-view-controls");
    if (!table || !controls) return;

    const tagToggle = document.getElementById("tracker-show-topic-tags");
    if (tagToggle) {
        const key = "dtt.tracker.showTopicTags";
        try { tagToggle.checked = localStorage.getItem(key) === "true"; } catch {}
        const showTags = () => table.classList.toggle("tracker-show-topic-tags", tagToggle.checked);
        tagToggle.addEventListener("change", () => {
            showTags();
            try { localStorage.setItem(key, String(tagToggle.checked)); } catch {}
        });
        showTags();
    }

    table.querySelectorAll("[data-tracker-column]").forEach(button => {
        const cells = table.getElementsByClassName(button.dataset.trackerColumn);
        const icon = button.querySelector("i");
        button.addEventListener("click", () => {
            const expanded = button.getAttribute("aria-pressed") !== "true";
            Array.from(cells).forEach(cell => cell.classList.toggle("expanded", expanded));
            button.setAttribute("aria-pressed", String(expanded));
            icon.classList.toggle("fa-angles-left", expanded);
            icon.classList.toggle("fa-angles-right", !expanded);
        });
    });

    table.querySelectorAll("[data-clear-tracker-filter]").forEach(button => {
        const input = document.getElementById(button.dataset.clearTrackerFilter);
        button.addEventListener("click", () => {
            input.value = "";
            input.dispatchEvent(new Event("input", { bubbles: true }));
            input.focus();
        });
    });

    const tbody = table.tBodies[0];
    const rows = Array.from(tbody.rows);
    const sortButtons = Array.from(table.querySelectorAll("[data-tracker-sort]"));
    const sortField = document.getElementById("tracker-sort-field");
    const sortDirection = document.getElementById("tracker-sort-direction");
    const groupPinned = document.getElementById("tracker-group-pinned");
    const headingToggles = Array.from(controls.querySelectorAll("[data-tracker-heading]"));
    const storageKey = "dtt.tracker.view";
    const dayColumns = {
        "last-done": ".right-frozen-last-done",
        "first-warn": ".right-frozen-first-warn",
        upcoming: ".right-frozen-upcoming",
        schedule: ".right-frozen-schedule"
    };
    let collator;
    try {
        collator = new Intl.Collator(table.dataset.trackerLocale, { sensitivity: "base" });
    } catch {
        collator = new Intl.Collator(undefined, { sensitivity: "base" });
    }
    const locale = collator.resolvedOptions().locale;

    function searchKey(text) {
        return text.normalize("NFC").toLocaleLowerCase(locale).normalize("NFD")
            .replace(/(\p{Script=Latin})\p{Mark}+/gu, "$1")
            .replaceAll("ı", "i").replaceAll("ς", "σ").replaceAll("ß", "ss");
    }

    const topicSearch = table.querySelector("#topicSearchBox");
    const categorySearch = table.querySelector("#categorySearchBox");
    const searchableRows = rows.map(row => ({
        row,
        topic: searchKey(row.dataset.trackerTopic ?? ""),
        category: searchKey(row.querySelector("td.left-frozen-category")?.title ?? "")
    }));

    function applyNameFilters() {
        const topic = searchKey(topicSearch?.value ?? "");
        const category = searchKey(categorySearch?.value ?? "");
        for (const result of searchableRows) {
            result.row.hidden = !result.topic.includes(topic) || !result.category.includes(category);
        }
    }

    topicSearch?.addEventListener("input", applyNameFilters);
    categorySearch?.addEventListener("input", applyNameFilters);
    applyNameFilters();

    let descending = false;

    let preferences = {};
    try {
        preferences = JSON.parse(localStorage.getItem(storageKey)) ?? {};
    } catch {
        // Storage may be unavailable. The controls still work on this page.
    }

    const savedHeadings = Array.isArray(preferences.compactHeadings) ? preferences.compactHeadings : [];
    groupPinned.checked = preferences.groupPinned !== false;
    headingToggles.forEach(toggle => {
        toggle.checked = !savedHeadings.includes(toggle.dataset.trackerHeading);
    });

    function applyHeadings() {
        const compactHeadings = headingToggles.filter(toggle => !toggle.checked)
            .map(toggle => toggle.dataset.trackerHeading);
        table.dataset.compactHeadings = compactHeadings.join(" ");
        sortButtons.forEach(button => {
            const compact = compactHeadings.includes(button.dataset.trackerSort);
            button.classList.toggle("tracker-heading-compact", compact);
            button.querySelector(".tracker-heading")?.classList.toggle("visually-hidden", compact);
        });
        return compactHeadings;
    }

    function savePreferences() {
        const compactHeadings = applyHeadings();
        try {
            localStorage.setItem(storageKey, JSON.stringify({ groupPinned: groupPinned.checked, compactHeadings }));
        } catch {
            // Keep the current choice for this page when storage is blocked.
        }
    }

    function updateDoneCount(row) {
        const count = row.querySelector("[data-tracker-done-count]");
        const done = row.querySelectorAll(".pivot-table-entry-cell.status-1").length;
        count.textContent = done;
    }

    function sortValue(row, field) {
        switch (field) {
            case "topic":
                return row.dataset.trackerTopic ?? "";
            case "category":
                return row.querySelector(".left-frozen-category")?.textContent.trim();
            case "done":
                return Number(row.querySelector("[data-tracker-done-count]").textContent);
            case "weight":
                return Number(row.querySelector(".tracker-weight-trigger").textContent);
            case "attachments":
                return Number(row.querySelector("[data-attachment-count]").dataset.attachmentCount);
            case "prediction": {
                const prediction = row.querySelector(".right-frozen-prediction").dataset.trackerPrediction;
                // Undefined predictions sort between today (0) and the next in-range day (1).
                return prediction === undefined ? 0.5 : Number(prediction);
            }
            default: {
                const value = row.querySelector(dayColumns[field]).dataset.trackerDay;
                return value === undefined ? undefined : Number(value);
            }
        }
    }

    table.addEventListener("tracker-weight-saved", () => {
        if (sortField.value === "weight") applySort();
    });

    function applySort() {
        const field = sortField.value;
        const direction = descending ? -1 : 1;
        const activeField = field || (groupPinned.checked ? "" : "topic");
        const sorted = rows.map(row => ({
            row,
            name: row.dataset.trackerTopic ?? "",
            id: Number(row.dataset.trackerTopicId),
            pinned: row.dataset.trackerPinned === "true",
            value: activeField ? sortValue(row, activeField) : undefined
        }));

        sorted.sort((a, b) => {
            if (groupPinned.checked && a.pinned !== b.pinned) return a.pinned ? -1 : 1;
            if (!activeField) return 0;
            if (a.value === undefined && b.value !== undefined) return 1;
            if (b.value === undefined && a.value !== undefined) return -1;
            const difference = a.value === b.value ? 0 :
                typeof a.value === "string" ? collator.compare(a.value, b.value) : a.value - b.value;
            return direction * difference || collator.compare(a.name, b.name) || a.id - b.id;
        });

        // Move existing rows so entry buttons, modal triggers and filtered rows retain their state.
        let nextRow = tbody.firstElementChild;
        sorted.forEach(({ row }) => {
            if (row === nextRow) {
                nextRow = nextRow.nextElementSibling;
            } else {
                tbody.insertBefore(row, nextRow);
            }
        });

        sortButtons.forEach(button => {
            const header = button.closest("th");
            if (button.dataset.trackerSort === field) {
                header.setAttribute("aria-sort", descending ? "descending" : "ascending");
            } else {
                header.removeAttribute("aria-sort");
            }
        });
        sortDirection.disabled = !field;
        sortDirection.textContent = descending ? "↓ Descending" : "↑ Ascending";
    }

    sortButtons.forEach(button => button.addEventListener("click", () => {
        const field = button.dataset.trackerSort;
        descending = sortField.value === field && !descending;
        sortField.value = field;
        applySort();
    }));
    sortField.addEventListener("change", () => {
        descending = false;
        applySort();
    });
    sortDirection.addEventListener("click", () => {
        descending = !descending;
        applySort();
    });
    groupPinned.addEventListener("change", () => {
        savePreferences();
        applySort();
    });
    headingToggles.forEach(toggle => toggle.addEventListener("change", savePreferences));

    function updateRowStats(row, stats) {
        const prediction = row.querySelector(".right-frozen-prediction");
        const { code, label, style, title } = stats.prediction;
        prediction.title = title;
        prediction.classList.toggle("status-3", style === "status-3");
        prediction.classList.toggle("status-5", style === "status-5");
        prediction.querySelector("a").textContent = label;
        if (code === null) delete prediction.dataset.trackerPrediction;
        else prediction.dataset.trackerPrediction = code;

        row.querySelectorAll("[data-tracker-metric]").forEach(cell => {
            const value = stats[cell.dataset.trackerMetric];
            cell.title = value.title;
            cell.classList.toggle(cell.dataset.trackerFilledClass, value.offset !== null);
            cell.replaceChildren();
            if (value.offset === null) {
                delete cell.dataset.trackerDay;
                delete cell.dataset.trackerMarkerDate;
                return;
            }
            cell.dataset.trackerDay = value.offset;
            cell.dataset.trackerMarkerDate = value.date;
            const button = document.createElement("button");
            button.type = "button";
            button.className = "tracker-day-entry";
            button.setAttribute("aria-label", value.title + " · Edit entry");
            const number = document.createElement("span");
            number.className = "tracker-day-number";
            if (value.offset < 0) {
                const minus = document.createElement("span");
                minus.className = "tracker-day-minus";
                minus.textContent = "-";
                number.append(minus);
            }
            const digits = document.createElement("span");
            digits.textContent = Math.abs(value.offset);
            number.append(digits);
            button.append(number);
            cell.append(button);
        });
    }

    table.addEventListener("tracker-status-updated", event => {
        const row = event.target.closest("tr");
        updateDoneCount(row);
        if (event.detail) updateRowStats(row, event.detail);
        if (sortField.value) applySort();
    });

    rows.forEach(updateDoneCount);
    applyHeadings();
    applySort();
    controls.hidden = false;

    const locatedTopic = table.querySelector(".tracker-topic-located");
    if (locatedTopic) {
        // Scroll after the initial sort and the legacy table layout handlers have run.
        document.addEventListener("DOMContentLoaded", () => requestAnimationFrame(() => {
            locatedTopic.focus({ preventScroll: true });
            locatedTopic.scrollIntoView({ behavior: "instant", block: "center", inline: "nearest" });
        }), { once: true });
    }
})();
