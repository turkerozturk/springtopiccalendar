(() => {
    const dialog = document.getElementById("tracker-quick-add");
    if (!dialog || window.dttTopicFinder) return;

    const form = dialog.querySelector("form");
    const name = form.querySelector("input");
    const categories = form.querySelector("#tracker-quick-add-category");
    const destination = form.querySelector("#tracker-quick-add-destination");
    const categoryFilter = form.querySelector("#quick-category-filter");
    const destinationFilter = form.querySelector("#quick-destination-filter");
    const idleCaption = form.querySelector("[data-idle-claim]");
    const repeat = form.querySelector("[data-idle-repeat]");
    const pin = form.querySelector("[data-idle-pin]");
    const shortcuts = form.querySelector("[data-idle-shortcuts]");
    const pinKey = "dtt.idle-pins." + document.getElementById("dtt-idle")?.dataset.scope;
    let pinned = new Set();
    let shortcutsRequest;
    const splitSection = form.querySelector("[data-idle-split]");
    const splitToggle = form.querySelector("[data-idle-split-toggle]");
    const splitPlan = form.querySelector("[data-idle-split-plan]");
    const splitRows = form.querySelector("[data-idle-split-rows]");
    const splitAdd = form.querySelector("[data-idle-split-add]");
    const splitEven = form.querySelector("[data-idle-split-even]");
    const splitBalance = form.querySelector("[data-idle-split-balance]");
    let allocations = [];
    let amountsEdited = false;
    const newTopic = form.querySelector("[data-quick-add-new]");
    const emptyCategories = form.querySelector("[data-quick-add-no-categories]");
    const matches = form.querySelector("[data-quick-add-matches]");
    const status = form.querySelector("[data-quick-add-status]");
    const submit = form.querySelector("[data-quick-add-submit]");
    const go = form.querySelector("[data-quick-add-go]");
    const endpoint = dialog.dataset.url;
    let requested;
    let searchTimer;
    let selectedOption;
    let canCreate = false;
    let categoriesLoaded = false;
    let busy = false;
    let savedChoice;
    let idleClaim;
    let range;
    const heading = dialog.querySelector("#tracker-quick-add-title");
    const defaultHeading = heading.textContent;
    let listsRequest;

    function filterOptions(input, select) {
        const fallback = select === categories ? "" : idleClaim ? "stay" : "upcoming";
        const count = window.dttSelectFilter.apply(select, input.value, fallback, idleClaim ? null : "stay");
        input.nextElementSibling.textContent = input.value.trim() ? count + (count === 1 ? " match" : " matches") : "";
        updateActions();
    }

    for (const [input, select] of [[categoryFilter, categories], [destinationFilter, destination]]) {
        const count = document.createElement("small");
        count.className = "text-body-secondary";
        count.setAttribute("role", "status");
        input.after(count);
        window.dttSelectFilter.bind(input, select, () => filterOptions(input, select));
    }
    const draftKey = "dtt.quick-add-draft:" + location.pathname + location.search;
    function draft() {
        try { return JSON.parse(sessionStorage.getItem(draftKey)); } catch { return null; }
    }

    const captured = () => idleClaim ? (idleClaim.through - idleClaim.since) / 1000 : 0;
    const allocated = () => allocations.reduce((sum, row) => sum + row.seconds, 0);
    const splitMode = () => idleClaim && !idleClaim.acrossDays && splitToggle.checked;

    function selection() {
        return {
            topicId: selectedOption ? Number(selectedOption.dataset.topicId) : null,
            name: name.value.trim(), categoryId: Number(categories.value) || null
        };
    }

    // Only remember IDs locally. A renamed, archived or out-of-profile topic must not leave a stale button.
    async function loadShortcuts() {
        shortcutsRequest?.abort();
        shortcuts.replaceChildren();
        pinned = new Set();
        if (!idleClaim) return;
        const request = shortcutsRequest = new AbortController();
        try {
            const ids = JSON.parse(localStorage.getItem(pinKey) || "[]");
            pinned = new Set(ids.filter(Number.isSafeInteger));
            if (!pinned.size) return;
            const query = new URLSearchParams({ ids: [...pinned].join(",") });
            const response = await fetch(shortcuts.dataset.url + "?" + query, { signal: request.signal, cache: "no-store" });
            if (!response.ok) throw new Error();
            const rows = await response.json();
            if (request.signal.aborted) return;
            for (const row of rows) {
                if (row.id === idleClaim.lastTarget?.id) continue;
                const button = document.createElement("button");
                button.type = "button";
                button.className = "btn btn-sm btn-outline-primary text-break me-1 mb-2";
                button.textContent = shortcuts.dataset.label.replace("{0}", () => row.name) + " · " + row.category;
                button.addEventListener("click", () => void saveSelection(false, row.id));
                shortcuts.append(button);
            }
            updateActions();
        } catch {
            if (!request.signal.aborted) status.textContent = pin.dataset.error;
        }
    }
    pin.addEventListener("click", () => {
        if (!selectedOption || !idleClaim || busy) return;
        const id = Number(selectedOption.dataset.topicId);
        const next = new Set(pinned);
        if (!next.delete(id)) next.add(id);
        try {
            localStorage.setItem(pinKey, JSON.stringify([...next]));
            void loadShortcuts();
            updateActions();
        } catch { status.textContent = pin.dataset.error; }
    });

    function updateActions() {
        const hasTopic = selectedOption || (canCreate && categories.value);
        go.hidden = Boolean(range);
        destination.parentElement.hidden = Boolean(range);
        go.disabled = busy || !selectedOption || Boolean(splitMode());
        repeat.hidden = !idleClaim?.lastTarget || Boolean(splitMode());
        repeat.disabled = busy;
        pin.hidden = !idleClaim || !selectedOption || Boolean(splitMode());
        pin.disabled = busy;
        pin.textContent = pinned.has(Number(selectedOption?.dataset.topicId)) ? pin.dataset.unpin : pin.dataset.pin;
        shortcuts.hidden = !idleClaim || !shortcuts.childElementCount || Boolean(splitMode()) || Boolean(name.value.trim());
        for (const button of shortcuts.children) button.disabled = busy;
        if (!repeat.hidden) repeat.textContent = repeat.dataset.label.replace("{0}", idleClaim.lastTarget.name ?? "#" + idleClaim.lastTarget.id);
        splitPlan.hidden = !splitMode();
        splitToggle.disabled = busy || idleClaim?.acrossDays || captured() < 2;
        splitAdd.disabled = busy || !hasTopic || allocations.length >= Math.min(20, captured());
        splitEven.disabled = busy || allocations.length < 2;
        if (splitMode()) {
            const left = captured() - allocated();
            const valid = allocations.length >= 2 && left === 0 && allocations.every(row => row.seconds > 0);
            submit.disabled = busy || !valid;
            submit.textContent = "Save split";
            splitBalance.textContent = left === 0 ? "All captured time allocated"
                : window.dttDuration(Math.abs(left)) + (left > 0 ? " left to allocate" : " over the captured time");
        } else {
            submit.disabled = busy || !hasTopic;
            submit.textContent = idleClaim ? (selectedOption ? "Add idle time" : "Create topic & add time")
                : canCreate && !selectedOption ? "Create topic & add for today" : "Add for today";
        }
        if (range) {
            submit.textContent = selectedOption ? "Add interval" : "Create topic & add interval";
            submit.disabled = busy || !hasTopic || !range.value();
            range.editor.disabled = busy;
        }
        [...splitRows.children].forEach((item, index) => {
            const row = allocations[index];
            const maximum = maximumFor(row);
            const disabled = busy || !splitMode();
            const amount = item.querySelector("input");
            amount.max = String(maximum);
            amount.disabled = disabled;
            item.querySelectorAll("button").forEach(button => {
                const minutes = Number(button.dataset.minutes);
                button.disabled = disabled || (minutes > 0 && row.seconds >= maximum) || (minutes < 0 && row.seconds <= 1);
            });
        });
    }

    function maximumFor(row) {
        return Math.max(0, captured() - allocated() + row.seconds);
    }

    function splitEvenly() {
        if (!allocations.length) return;
        const seconds = Math.floor(captured() / allocations.length);
        const extra = captured() % allocations.length;
        allocations.forEach((row, index) => { row.seconds = seconds + (index < extra ? 1 : 0); });
    }

    function renderAllocations() {
        splitRows.replaceChildren(...allocations.map(row => {
            const item = document.createElement("li");
            item.className = "border rounded p-2";
            const title = document.createElement("div");
            title.className = "text-break small fw-semibold";
            title.textContent = row.label;
            const controls = document.createElement("div");
            controls.className = "d-flex flex-wrap align-items-center gap-1 mt-1";
            const amount = document.createElement("input");
            amount.type = "number";
            amount.min = "1";
            amount.step = "1";
            amount.inputMode = "numeric";
            amount.className = "form-control form-control-sm";
            amount.style.width = "calc(5ch + 2rem)";
            amount.setAttribute("aria-label", "Seconds for " + row.label);
            const preview = document.createElement("output");
            preview.className = "font-monospace small";
            function renderAmount() {
                amount.value = row.seconds || "";
                preview.value = window.dttDuration(row.seconds);
            }
            function setAmount(value) {
                row.seconds = Math.min(maximumFor(row), Math.max(0, Math.trunc(value) || 0));
                amountsEdited = true;
                renderAmount();
                updateActions();
            }
            amount.addEventListener("input", () => setAmount(amount.valueAsNumber));
            renderAmount();

            const adjust = document.createElement("div");
            adjust.className = "btn-group btn-group-sm";
            adjust.setAttribute("role", "group");
            adjust.setAttribute("aria-label", "Adjust minutes for " + row.label);
            for (const minutes of [-30, -5, -1, 1, 5, 30]) {
                const button = document.createElement("button");
                button.type = "button";
                button.className = "btn btn-outline-secondary px-1";
                button.dataset.minutes = String(minutes);
                button.textContent = (minutes > 0 ? "+" : "") + minutes;
                button.setAttribute("aria-label", (minutes > 0 ? "Add " : "Subtract ") + Math.abs(minutes) + " minutes");
                button.addEventListener("click", () => setAmount(Math.max(1, row.seconds + minutes * 60)));
                adjust.append(button);
            }
            controls.append(amount, preview, adjust);
            const actions = document.createElement("div");
            actions.className = "d-flex gap-2 mt-1";
            for (const [text, action] of [
                ["Use remaining", () => setAmount(maximumFor(row))],
                ["Remove", () => {
                    allocations = allocations.filter(value => value !== row);
                    if (!amountsEdited) splitEvenly();
                    name.focus();
                    renderAllocations();
                }]
            ]) {
                const button = document.createElement("button");
                button.type = "button";
                button.className = "btn btn-sm btn-outline-secondary";
                button.textContent = text;
                button.addEventListener("click", action);
                actions.append(button);
            }
            item.append(title, controls, actions);
            return item;
        }));
        updateActions();
    }

    function queueTopic() {
        if (splitAdd.disabled) return;
        const part = selection();
        const duplicate = allocations.some(row => part.topicId != null ? row.topicId === part.topicId
            : row.topicId == null && row.name.toLocaleLowerCase() === part.name.toLocaleLowerCase());
        if (duplicate) {
            status.textContent = "This topic is already in the split.";
            return;
        }
        allocations.push({ ...part, label: selectedOption?.textContent ?? part.name,
            seconds: Math.max(0, captured() - allocated()) });
        if (!amountsEdited) splitEvenly();
        name.value = "";
        name.dispatchEvent(new Event("input"));
        name.focus();
        renderAllocations();
    }

    splitToggle.addEventListener("change", updateActions);
    splitAdd.addEventListener("click", queueTopic);
    splitEven.addEventListener("click", () => {
        amountsEdited = false;
        splitEvenly();
        renderAllocations();
    });

    async function loadCategories(signal) {
        if (categoriesLoaded) return;
        const response = await fetch(endpoint + "/categories", { signal });
        if (!response.ok) throw new Error();
        const rows = await response.json();
        for (const row of rows) {
            categories.add(new Option([row.group, row.name].filter(Boolean).join(" / "), row.id));
        }
        emptyCategories.hidden = rows.length !== 0;
        categoriesLoaded = true;
        filterOptions(categoryFilter, categories);
    }

    function clearSearch() {
        requested?.abort();
        clearTimeout(searchTimer);
        canCreate = false;
        selectedOption = null;
        name.removeAttribute("aria-activedescendant");
        name.setAttribute("aria-expanded", "false");
        if (newTopic) newTopic.hidden = true;
        matches.replaceChildren();
        updateActions();
    }

    async function lookup(query) {
        const controller = new AbortController();
        requested = controller;
        const { signal } = controller;
        try {
            const response = await fetch(endpoint + "?" + new URLSearchParams({ q: query }), { signal });
            if (!response.ok) throw new Error();
            const rows = await response.json();
            if (signal.aborted) return;

            const recovered = savedChoice?.name.trim() === query ? savedChoice : null;
            savedChoice = null;
            const exact = rows.filter(row => row.exact);
            for (const row of rows) {
                const item = document.createElement("button");
                item.type = "button";
                item.id = "tracker-quick-add-topic-" + row.id;
                item.dataset.topicId = row.id;
                item.tabIndex = -1;
                item.setAttribute("role", "option");
                item.setAttribute("aria-selected", "false");
                item.className = "list-group-item list-group-item-action text-break";
                item.textContent = row.name + " · " + row.category;
                item.addEventListener("click", () => {
                    selectTopic(item);
                    name.focus({ preventScroll: true });
                });
                matches.append(item);
            }
            name.setAttribute("aria-expanded", String(rows.length > 0));
            if (exact.length) {
                status.textContent = rows.length ? "Select a matching topic." : "No matching topics.";
                if (exact.length === 1) selectTopic(matches.children[rows.indexOf(exact[0])]);
            } else {
                await loadCategories(signal);
                if (signal.aborted) return;
                if (recovered?.category) categories.value = recovered.category;
                canCreate = true;
                newTopic.hidden = Boolean(selectedOption);
                status.textContent = rows.length ? "Select an existing topic or create this name." : "No existing topic matches this name.";
            }
            if (recovered?.topic) {
                const option = [...matches.children].find(item => item.dataset.topicId === recovered.topic);
                if (option) selectTopic(option);
            }
            updateActions();
        } catch {
            if (!signal.aborted) status.textContent = "Could not load topics or categories. Change the search to retry.";
        }
    }

    function selectTopic(option) {
        if (busy) return;
        if (selectedOption) {
            selectedOption.classList.remove("active");
            selectedOption.setAttribute("aria-selected", "false");
        }
        selectedOption = option;
        option.classList.add("active");
        option.setAttribute("aria-selected", "true");
        name.setAttribute("aria-activedescendant", option.id);
        if (newTopic) newTopic.hidden = true;
        updateActions();
    }

    function loadLists() {
        listsRequest ??= fetch(endpoint + "/lists").then(async response => {
            if (!response.ok) throw new Error();
            for (const row of await response.json()) {
                const value = "list:" + row.id;
                if (![...destination.options].some(option => option.value === value)) {
                    destination.add(new Option("List · " + row.name, value));
                }
            }
        }).catch(() => { listsRequest = null; });
        return listsRequest;
    }

    function show(claim = null, interval = null) {
        if (dialog.open || document.querySelector("dialog[open], .modal.show, .offcanvas.show")) return;
        range = interval;
        if (range) {
            heading.textContent = "Add time · " + range.editor.dataset.day;
            name.labels[0].before(range.editor);
            range.editor.hidden = range.editor.disabled = false;
        }
        savedChoice = range ? null : draft();
        idleClaim = claim ?? savedChoice?.idle ?? null;
        categoryFilter.value = destinationFilter.value = "";
        filterOptions(categoryFilter, categories);
        filterOptions(destinationFilter, destination);
        destination.value = idleClaim ? "stay" : dialog.dataset.listId ? "list:" + dialog.dataset.listId : "upcoming";
        const recoveredSplit = idleClaim && savedChoice?.idle?.since === idleClaim.since
            && savedChoice.idle.through === idleClaim.through && savedChoice.allocations?.length;
        splitToggle.checked = Boolean(recoveredSplit && !idleClaim.acrossDays);
        allocations = recoveredSplit ? savedChoice.allocations : [];
        amountsEdited = Boolean(recoveredSplit);
        splitSection.hidden = !idleClaim;
        renderAllocations();
        dialog.querySelector("#tracker-quick-add-keyboard").textContent = idleClaim
            ? "Use the Up or Down arrow to select a result. In a split, Enter queues the topic."
            : "Use the Up or Down arrow to select a result. Enter opens its category tracker.";
        idleCaption.hidden = !idleClaim;
        if (idleClaim) {
            const seconds = (idleClaim.through - idleClaim.since) / 1000;
            idleCaption.textContent = "Idle time to add · " + window.dttDuration(seconds)
                + (idleClaim.acrossDays ? " · Multiple days. Choose one topic." : "");
        }
        if (range) dialog.querySelector("#tracker-quick-add-keyboard").textContent =
            "Use the Up or Down arrow to select a result. Enter adds the interval.";
        void loadShortcuts();
        dialog.showModal();
        updateActions();
        const savedChoiceForOpen = savedChoice;
        if (!range) void loadLists().then(() => {
            if (!dialog.open || savedChoice !== savedChoiceForOpen) return;
            filterOptions(destinationFilter, destination);
            if (!idleClaim && savedChoiceForOpen?.destination && !destinationFilter.value &&
                [...destination.options].some(option => !option.disabled && option.value === savedChoiceForOpen.destination)) {
                destination.value = savedChoiceForOpen.destination;
            }
        });
        if (savedChoice) {
            name.value = savedChoice.name;
            name.dispatchEvent(new Event("input"));
        }
        name.focus();
    }

    window.dttTopicFinder = { open: show, openInterval(interval) { show(null, interval); } };
    dialog.addEventListener("coverage-change", updateActions);
    document.querySelectorAll("[data-topic-finder-open]").forEach(button => {
        button.hidden = false;
        button.addEventListener("click", () => show());
    });
    dialog.querySelector("[data-quick-add-close]").addEventListener("click", () => {
        if (!busy) dialog.close();
    });
    dialog.addEventListener("cancel", event => {
        if (busy) event.preventDefault();
    });
    dialog.addEventListener("close", () => {
        shortcutsRequest?.abort();
        if (range) {
            range.editor.hidden = range.editor.disabled = true;
            range = null;
            heading.textContent = defaultHeading;
        }
        idleClaim = null;
        allocations = [];
        amountsEdited = false;
        renderAllocations();
        form.reset();
        clearSearch();
        status.textContent = "";
    });
    document.addEventListener("keydown", event => {
        if (event.defaultPrevented || event.key !== "/" || event.repeat || event.isComposing ||
            event.altKey || event.ctrlKey || event.metaKey ||
            event.target.closest?.("input, textarea, select, [role='textbox']") || event.target.isContentEditable ||
            dialog.open || document.querySelector("dialog[open], .modal.show, .offcanvas.show")) return;

        event.preventDefault();
        show();
    });
    name.addEventListener("input", () => {
        clearSearch();
        const query = name.value.trim();
        status.textContent = query ? "Searching…" : "";
        if (query) searchTimer = setTimeout(() => lookup(query), 175);
    });
    name.addEventListener("keydown", event => {
        if (event.isComposing || event.keyCode === 229 || busy ||
            event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;

        if (event.key === "Enter" && (selectedOption || splitMode())) {
            event.preventDefault();
            if (splitMode()) queueTopic();
            else if (idleClaim || range) form.requestSubmit(submit);
            else go.click();
        } else if ((event.key === "ArrowDown" || event.key === "ArrowUp") && matches.childElementCount) {
            event.preventDefault();
            const options = Array.from(matches.children);
            const current = options.indexOf(selectedOption);
            const step = event.key === "ArrowDown" ? 1 : -1;
            const index = current < 0 && step < 0 ? options.length - 1
                : Math.max(0, Math.min(options.length - 1, current + step));
            const option = options[index];
            selectTopic(option);
            option.scrollIntoView({ block: "nearest" });
        }
    });
    categories?.addEventListener("change", updateActions);
    go.addEventListener("click", () => {
        if (go.disabled) return;
        const destination = new URL(dialog.dataset.trackerUrl, location.href);
        destination.searchParams.set("focusTopicId", selectedOption.dataset.topicId);
        location.assign(destination);
    });

    form.addEventListener("submit", event => {
        event.preventDefault();
        void saveSelection(false);
    });
    repeat.addEventListener("click", () => { void saveSelection(true); });

    async function saveSelection(repeating, shortcutId = null) {
        if (busy || (shortcutId != null ? shortcuts.hidden : repeating ? repeat.hidden : submit.disabled)) return;
        const interval = range?.value();
        if (range && !interval) return;
        const isSplit = !repeating && Boolean(splitMode());
        busy = true;
        name.disabled = true;
        categories.disabled = true;
        destination.disabled = true;
        categoryFilter.disabled = destinationFilter.disabled = true;
        const target = destination.value;
        const listId = target.startsWith("list:") ? Number(target.slice(5)) : null;
        updateActions();
        status.textContent = "Adding…";

        try {
            if (range) {
                const response = await window.dttSession.write(endpoint + "/interval", {
                    method: "POST", headers: { "Content-Type": "application/json" },
                    body: JSON.stringify({ ...selection(), ...interval })
                });
                const result = await response.json();
                if (!response.ok) {
                    status.textContent = result.message || "Could not add this interval. Refresh the report.";
                    return;
                }
                range.saved(interval, result);
                return;
            }
            const idle = idleClaim ? { since: idleClaim.since, through: idleClaim.through } : null;
            const response = await window.dttSession.write(endpoint + (repeating ? "/repeat" : isSplit ? "/split" : ""), {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify(isSplit ? { listId, idle, allocations: allocations.map(
                    ({ topicId, name, categoryId, seconds }) => ({ topicId, name, categoryId, seconds })) }
                    : repeating ? { topicId: idleClaim.lastTarget.id, listId, idle }
                    : shortcutId != null ? { topicId: shortcutId, listId, idle } : { ...selection(), listId, idle })
            });
            if (response.status === 422) {
                status.textContent = "Idle time changed. Close this dialog and use + to select the current time.";
                try { sessionStorage.removeItem(draftKey); } catch {}
                return;
            }
            if (isSplit && !response.ok) {
                const problem = await response.json();
                status.textContent = problem.message ?? "Could not save the split.";
                return;
            }
            if (repeating && (response.status === 404 || response.status === 409)) {
                idleClaim.lastTarget = null;
                status.textContent = repeat.dataset.unavailable;
                return;
            }
            if (response.status === 409) {
                name.dispatchEvent(new Event("input"));
                return;
            }
            if (!response.ok) throw new Error();
            const result = await response.json();
            try { sessionStorage.removeItem(draftKey); } catch {}
            if (idleClaim && target === "stay") {
                dialog.close();
                window.dttIdle?.saved(result);
                for (const detail of result.credits) {
                    document.dispatchEvent(new CustomEvent("idle-time-saved", { detail }));
                }
                return;
            }
            const upcoming = new URL(dialog.dataset.upcomingUrl, location.href);
            const sameTracker = listId ? String(listId) === dialog.dataset.listId
                : target === "upcoming" && location.pathname === upcoming.pathname;
            const next = new URL(sameTracker ? location.href
                : listId ? dialog.dataset.listUrl : target === "category" ? dialog.dataset.trackerUrl : upcoming,
                location.href);
            if (listId) next.searchParams.set("listId", listId);
            if (target === "category") {
                next.searchParams.set("focusTopicId", result.topicId);
                if (idleClaim) next.searchParams.set("focusDate", result.date);
            }
            if (idleClaim) next.searchParams.set("addedDate", result.date);
            next.searchParams.set("addedTopic", result.topicId);
            if (!isSplit && !result.entryCreated) next.searchParams.set("existingToday", "1");
            else next.searchParams.delete("existingToday");
            if (result.creditedSeconds) next.searchParams.set("creditedSeconds", result.creditedSeconds);
            else next.searchParams.delete("creditedSeconds");
            if (isSplit) {
                next.searchParams.set("allocatedEntries", result.allocatedEntries);
                window.dttTrackerHighlights.remember(result.topicIds
                    .filter(topicId => topicId !== result.topicId).map(topicId => ({ topicId, date: result.date })));
            } else next.searchParams.delete("allocatedEntries");
            if (result.creditDates?.length > 1) {
                next.searchParams.set("creditedDays", result.creditDates.length);
                window.dttTrackerHighlights.remember(result.creditDates.filter(date => date !== result.date)
                    .map(date => ({ topicId: result.topicId, date })));
            }
            location.assign(next);
            return;
        } catch (error) {
            if (range && error instanceof window.dttSession.SessionExpired) {
                window.dttSession.notice(error, form);
                return;
            }
            if (error instanceof window.dttSession.SessionExpired) {
                try {
                    sessionStorage.setItem(draftKey, JSON.stringify({
                        name: name.value, category: categories.value, topic: selectedOption?.dataset.topicId,
                        destination: target, idle: idleClaim, allocations: isSplit ? allocations : null
                    }));
                } catch {}
                window.dttSession.notice(error);
            }
            status.textContent = "Could not confirm the add. Try again.";
        } finally {
            busy = false;
            name.disabled = false;
            categories.disabled = false;
            destination.disabled = false;
            categoryFilter.disabled = destinationFilter.disabled = false;
            updateActions();
        }
    }

    if (dialog.dataset.added) document.addEventListener("DOMContentLoaded", () => {
        if (document.querySelector("#pivot-table[data-restoring-tags]")) return;
        const row = [...document.querySelectorAll("tr[data-tracker-topic-id]")]
            .find(item => item.dataset.trackerTopicId === dialog.dataset.added);
        const cell = row?.querySelector(`[data-date-local="${dialog.dataset.addedDate || dialog.dataset.today}"]`);
        const current = new URL(location.href);
        const result = document.getElementById("tracker-quick-add-result");
        const credited = Number(current.searchParams.get("creditedSeconds"));
        const allocatedEntries = Number(current.searchParams.get("allocatedEntries"));
        const creditedDays = Number(current.searchParams.get("creditedDays"));
        result.textContent = allocatedEntries > 1 ? window.dttDuration(credited) + " split across " + allocatedEntries + " entries."
            : creditedDays > 1 ? window.dttDuration(credited) + " added across " + creditedDays + " days."
            : credited > 0 ? window.dttDuration(credited) + " added to the entry."
            : current.searchParams.has("existingToday") ? "Today's existing entry was kept." : "Not marked entry added for today.";
        result.hidden = false;
        if (row) window.dttTrackerHighlights.paint(row, cell);
        requestAnimationFrame(() => (cell ?? row)?.scrollIntoView({ block: "nearest", inline: "center" }));
        if (row && current.searchParams.get("focusTopicId") === dialog.dataset.added) {
            current.searchParams.set("categoryId", row.dataset.trackerCategoryId);
            current.searchParams.delete("focusTopicId");
            if (current.searchParams.has("addedDate")) current.searchParams.delete("focusDate");
        }
        for (const key of ["addedTopic", "existingToday", "creditedSeconds", "allocatedEntries", "creditedDays", "addedDate"]) current.searchParams.delete(key);
        history.replaceState(history.state, "", current);
    }, { once: true });
})();
