(() => {
    const picker = document.getElementById("entry-link-picker");
    if (!picker) return;
    const sourceDate = document.getElementById("entry-date") || document.getElementById("topicEntryDate") || document.getElementById("entryDatePicker");
    const date = document.getElementById("entry-link-date");
    const query = document.getElementById("entry-link-query");
    const message = document.getElementById("entry-link-message");
    const results = document.getElementById("entry-link-results");
    const pending = document.getElementById("entry-link-pending");
    const previous = document.getElementById("entry-link-prev");
    const next = document.getElementById("entry-link-next");
    const statuses = ["Not marked", "Done", "Warning"];
    const selected = new Set(Array.from(pending.children, item => item.dataset.entryId));
    let followsSource = true;
    let page = 0;
    let request;
    let timer;

    function element(tag, text, className) {
        const node = document.createElement(tag);
        node.textContent = text;
        node.className = className;
        return node;
    }

    function button(text, className) {
        const node = element("button", text, className);
        node.type = "button";
        return node;
    }

    function add(entry) {
        if (selected.has(String(entry.entryId))) return;
        if (selected.size >= 100) {
            message.textContent = "Add up to 100 links per save.";
            return;
        }
        const item = element("li", "", "list-group-item d-flex flex-wrap align-items-center justify-content-between gap-2");
        item.dataset.entryId = String(entry.entryId);
        const input = document.createElement("input");
        input.type = "hidden";
        input.name = "linkEntryIds";
        input.value = item.dataset.entryId;
        item.append(element("span", entry.label ?? (entry.name + " · " + entry.date), "text-break"), input,
            button("Undo", "btn btn-sm btn-outline-secondary"));
        pending.append(item);
        selected.add(item.dataset.entryId);
    }

    pending.addEventListener("restore-entry-links", event => {
        selected.clear();
        pending.replaceChildren();
        for (const row of event.detail) add(row);
        if (picker.open) refresh();
    });

    pending.addEventListener("click", event => {
        const undo = event.target.closest("button");
        if (!undo) return;
        const item = undo.closest("li");
        selected.delete(item.dataset.entryId);
        item.remove();
        results.querySelectorAll("button").forEach(option => {
            if (option.dataset.entryId === item.dataset.entryId) {
                option.disabled = false;
                option.focus();
            }
        });
    });

    function refresh(delay = 0) {
        clearTimeout(timer);
        request?.abort();
        results.replaceChildren();
        previous.hidden = true;
        next.hidden = true;
        if (!picker.open) return;
        message.textContent = date.value ? "Loading entries…" : "Choose a date.";
        if (!date.value) return;
        timer = setTimeout(async () => {
            const controller = new AbortController();
            request = controller;
            const params = new URLSearchParams({ date: date.value, page, q: query.value.trim() });
            if (picker.dataset.entryId) params.set("entryId", picker.dataset.entryId);
            try {
                const response = await fetch(picker.dataset.url + "?" + params, { signal: controller.signal });
                if (!response.ok || response.redirected) throw new Error();
                const data = await response.json();
                if (controller.signal.aborted) return;
                message.textContent = data.entries.length ? "Select an entry to link." : "No matching entries for this date.";
                previous.hidden = page === 0;
                next.hidden = !data.hasNext;
                for (const entry of data.entries) {
                    const id = String(entry.entryId);
                    const option = button(entry.name, "list-group-item list-group-item-action text-break");
                    option.dataset.entryId = id;
                    option.disabled = selected.has(id);
                    option.append(element("small", [entry.categoryName, statuses[entry.status], "#" + id]
                        .filter(Boolean).join(" · "), "d-block text-body-secondary"));
                    option.addEventListener("click", () => {
                        add(entry);
                        option.disabled = selected.has(id);
                    });
                    results.append(option);
                }
            } catch {
                if (!controller.signal.aborted) message.textContent = "Could not load entries.";
            }
        }, delay);
    }

    function useSourceDate() {
        const chosen = sourceDate?.value || picker.dataset.sourceDate;
        date.value = chosen || "";
        page = 0;
        refresh();
    }

    picker.addEventListener("toggle", () => {
        if (followsSource) useSourceDate();
        else refresh();
    });
    const sourceChanged = () => { if (followsSource) useSourceDate(); };
    sourceDate?.addEventListener("change", sourceChanged);
    if (sourceDate?.id === "entryDatePicker") {
        $(sourceDate.closest(".entryDateStyle")).on("changeDate", sourceChanged);
    }
    date.addEventListener("change", () => {
        followsSource = false;
        page = 0;
        refresh();
    });
    document.getElementById("entry-link-same-date").addEventListener("click", () => {
        followsSource = true;
        useSourceDate();
    });
    query.addEventListener("input", () => {
        page = 0;
        refresh(180);
    });
    for (const field of [query, date]) {
        field.addEventListener("keydown", event => {
            if (event.key === "Enter" && !event.ctrlKey) event.preventDefault();
        });
    }
    previous.addEventListener("click", () => { page--; refresh(); });
    next.addEventListener("click", () => { page++; refresh(); });
    if (picker.open) useSourceDate();
})();
