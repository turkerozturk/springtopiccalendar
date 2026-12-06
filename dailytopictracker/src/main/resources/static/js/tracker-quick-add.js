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
    let selectedOption;
    let canCreate = false;
    let categoriesLoaded = false;
    let busy = false;
    let savedChoice;
    const draftKey = "dtt.quick-add-draft:" + location.pathname + location.search;
    function draft() {
        try { return JSON.parse(sessionStorage.getItem(draftKey)); } catch { return null; }
    }

    function updateActions() {
        go.disabled = busy || !selectedOption;
        if (!allowAdd) return;
        submit.disabled = busy || !(selectedOption || (canCreate && categories.value));
        submit.textContent = canCreate && !selectedOption ? "Create topic & add for today" : "Add for today";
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
            if (exact.length || !allowAdd) {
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

    function show() {
        if (dialog.open || document.querySelector("dialog[open], .modal.show, .offcanvas.show")) return;
        dialog.showModal();
        savedChoice = allowAdd ? draft() : null;
        if (savedChoice) {
            name.value = savedChoice.name;
            name.dispatchEvent(new Event("input"));
        }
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
    name.addEventListener("keydown", event => {
        if (event.isComposing || event.keyCode === 229 || busy ||
            event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;

        if (event.key === "Enter" && selectedOption) {
            event.preventDefault();
            go.click();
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
            const response = await window.dttSession.write(endpoint, {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({
                    topicId: selectedOption ? Number(selectedOption.dataset.topicId) : null,
                    name: name.value.trim(), categoryId: Number(categories.value) || null,
                    listId: Number(dialog.dataset.listId) || null
                })
            });
            if (response.status === 409) {
                name.dispatchEvent(new Event("input"));
                return;
            }
            if (!response.ok) throw new Error();
            const result = await response.json();
            try { sessionStorage.removeItem(draftKey); } catch {}
            const next = new URL(dialog.dataset.return, location.href);
            next.searchParams.set("addedTopic", result.topicId);
            if (!result.entryCreated) next.searchParams.set("existingToday", "1");
            location.assign(next);
            return;
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) {
                try {
                    sessionStorage.setItem(draftKey, JSON.stringify({
                        name: name.value, category: categories.value, topic: selectedOption?.dataset.topicId
                    }));
                } catch {}
                window.dttSession.notice(error);
            }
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
