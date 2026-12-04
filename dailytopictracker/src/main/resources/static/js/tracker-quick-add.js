(() => {
    const dialog = document.getElementById("tracker-quick-add");
    if (!dialog) return;
    const allowAdd = dialog.dataset.allowAdd === "true";

    const form = dialog.querySelector("form");
    const name = form.querySelector("input");
    const categories = form.querySelector("select");
    const newTopic = form.querySelector("[data-quick-add-new]");
    const emptyCategories = form.querySelector("[data-quick-add-no-categories]");
    const matches = form.querySelector("[data-quick-add-matches]");
    const status = form.querySelector("[data-quick-add-status]");
    const submit = form.querySelector("[data-quick-add-submit]");
    const go = form.querySelector("[data-quick-add-go]");
    const endpoint = dialog.dataset.url;
    let requested;
    let searchTimer;
    let selected;
    let canCreate = false;
    let categoriesLoaded = false;
    let busy = false;

    function updateActions() {
        go.disabled = busy || !selected;
        if (!allowAdd) return;
        submit.disabled = busy || !(selected || (canCreate && categories.value));
        submit.textContent = canCreate && !selected ? "Create topic & add for today" : "Add for today";
    }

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
    }

    function clearSearch() {
        requested?.abort();
        clearTimeout(searchTimer);
        canCreate = false;
        selected = null;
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

            const exact = rows.filter(row => row.exact);
            for (const row of rows) {
                const item = document.createElement("button");
                item.type = "button";
                item.className = "list-group-item list-group-item-action text-break";
                item.textContent = row.name + " · " + row.category;
                item.setAttribute("aria-pressed", "false");
                item.addEventListener("click", () => selectTopic(row.id, item));
                matches.append(item);
            }
            if (exact.length || !allowAdd) {
                status.textContent = rows.length ? "Select a matching topic." : "No matching topics.";
                if (exact.length === 1) selectTopic(exact[0].id, matches.children[rows.indexOf(exact[0])]);
            } else {
                await loadCategories(signal);
                if (signal.aborted) return;
                canCreate = true;
                newTopic.hidden = Boolean(selected);
                status.textContent = rows.length ? "Select an existing topic or create this name." : "No existing topic matches this name.";
            }
            updateActions();
        } catch {
            if (!signal.aborted) status.textContent = "Could not load topics or categories. Change the search to retry.";
        }
    }

    function selectTopic(id, item) {
        if (busy) return;
        selected = id;
        for (const button of matches.children) {
            button.classList.toggle("active", button === item);
            button.setAttribute("aria-pressed", String(button === item));
        }
        if (newTopic) newTopic.hidden = true;
        updateActions();
    }

    function show() {
        if (dialog.open || document.querySelector("dialog[open], .modal.show, .offcanvas.show")) return;
        dialog.showModal();
        name.focus();
    }

    document.querySelectorAll("[data-topic-finder-open]").forEach(button => {
        button.hidden = false;
        button.addEventListener("click", show);
    });
    dialog.querySelector("[data-quick-add-close]").addEventListener("click", () => {
        if (!busy) dialog.close();
    });
    dialog.addEventListener("cancel", event => {
        if (busy) event.preventDefault();
    });
    dialog.addEventListener("close", () => {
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
    categories?.addEventListener("change", updateActions);
    go.addEventListener("click", () => {
        if (go.disabled) return;
        const destination = new URL(dialog.dataset.trackerUrl, location.href);
        destination.searchParams.set("focusTopicId", selected);
        location.assign(destination);
    });

    form.addEventListener("submit", async event => {
        event.preventDefault();
        if (!allowAdd) {
            go.click();
            return;
        }
        if (submit.disabled) return;
        busy = true;
        name.disabled = true;
        categories.disabled = true;
        updateActions();
        status.textContent = "Adding…";

        try {
            const csrfName = document.querySelector('meta[name="_csrf_header"]').content;
            const csrfToken = document.querySelector('meta[name="_csrf"]').content;
            const response = await fetch(endpoint, {
                method: "POST",
                headers: { "Content-Type": "application/json", [csrfName]: csrfToken },
                body: JSON.stringify({
                    topicId: selected, name: name.value.trim(), categoryId: Number(categories.value) || null,
                    listId: Number(dialog.dataset.listId) || null
                })
            });
            if (response.status === 409) {
                name.dispatchEvent(new Event("input"));
                return;
            }
            if (!response.ok) throw new Error();
            const result = await response.json();
            const next = new URL(dialog.dataset.return, location.href);
            next.searchParams.set("addedTopic", result.topicId);
            if (!result.entryCreated) next.searchParams.set("existingToday", "1");
            location.assign(next);
            return;
        } catch {
            status.textContent = "Could not confirm the add. Try again.";
        } finally {
            busy = false;
            name.disabled = false;
            categories.disabled = false;
            updateActions();
        }
    });

    if (dialog.dataset.added) {
        const row = [...document.querySelectorAll("tr[data-tracker-topic-id]")]
            .find(item => item.dataset.trackerTopicId === dialog.dataset.added);
        const cell = row?.querySelector(`[data-date-local="${dialog.dataset.today}"]`);
        const current = new URL(location.href);
        const result = document.getElementById("tracker-quick-add-result");
        result.textContent = current.searchParams.has("existingToday") ? "Today's existing entry was kept." : "Not marked entry added for today.";
        result.hidden = false;
        cell?.classList.add("tracker-quick-added");
        requestAnimationFrame(() => (cell ?? row)?.scrollIntoView({ block: "nearest", inline: "center" }));
        history.replaceState(history.state, "", dialog.dataset.return);
    }
})();
