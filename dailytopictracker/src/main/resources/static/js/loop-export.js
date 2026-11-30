(() => {
    const container = document.getElementById("loop-export");
    const search = document.getElementById("loop-topic-search");
    const choices = document.getElementById("loop-topic-results");
    const selectedList = document.getElementById("loop-selected");
    const count = document.getElementById("loop-selected-count");
    const status = document.getElementById("loop-export-status");
    const download = document.getElementById("loop-export-download");
    const previous = document.getElementById("loop-prev");
    const next = document.getElementById("loop-next");
    const selected = new Map([...selectedList.querySelectorAll("[data-id]")].map(row => [
        row.dataset.id, { id: row.dataset.id, name: row.dataset.name, category: row.dataset.category }
    ]));
    let page = 0;
    let debounce;
    let pending;

    const el = (tag, className, text = "") => {
        const element = document.createElement(tag);
        element.className = className;
        element.textContent = text;
        return element;
    };

    function updateSelected() {
        selectedList.replaceChildren();
        for (const topic of selected.values()) {
            const row = el("li", "list-group-item d-flex align-items-center justify-content-between gap-2");
            const name = el("span", "text-break", topic.name);
            name.append(el("small", "d-block text-body-secondary", topic.category));
            const remove = el("button", "btn btn-sm btn-outline-secondary", "Remove");
            remove.type = "button";
            remove.setAttribute("aria-label", "Remove " + topic.name);
            remove.addEventListener("click", () => {
                selected.delete(topic.id);
                updateSelected();
                synchronizeChoices();
            });
            const id = document.createElement("input");
            id.type = "hidden";
            id.name = "ids";
            id.value = topic.id;
            row.append(name, id, remove);
            selectedList.append(row);
        }
        count.textContent = selected.size + " selected";
        download.disabled = selected.size === 0;
    }

    function synchronizeChoices() {
        choices.querySelectorAll("[data-topic-id]").forEach(input => {
            input.checked = selected.has(input.dataset.topicId);
        });
    }

    function addChoice(row) {
        const topic = { id: String(row.id), name: row.name || "Topic #" + row.id, category: row.categoryName };
        const item = el("li", "list-group-item");
        const label = el("label", "d-flex align-items-start gap-2 text-break");
        const input = el("input", "form-check-input flex-shrink-0");
        input.type = "checkbox";
        input.dataset.topicId = topic.id;
        input.checked = selected.has(topic.id);
        input.addEventListener("change", () => {
            if (input.checked) selected.set(topic.id, topic);
            else selected.delete(topic.id);
            updateSelected();
        });
        const name = el("span", "", topic.name);
        name.append(el("small", "d-block text-body-secondary", topic.category));
        label.append(input, name);
        item.append(label);
        choices.append(item);
    }

    async function load() {
        pending?.abort();
        const request = new AbortController();
        pending = request;
        status.textContent = "Loading topics…";
        try {
            const params = new URLSearchParams({ q: search.value, page });
            const response = await fetch(container.dataset.topicsUrl + "?" + params, { signal: request.signal });
            if (!response.ok || response.redirected) throw new Error();
            const result = await response.json();
            if (request.signal.aborted) return;
            page = result.page;
            choices.replaceChildren();
            result.topics.forEach(addChoice);
            previous.hidden = page === 0;
            next.hidden = !result.hasNext;
            status.textContent = result.topics.length ? "Page " + (page + 1) : "No matching topics.";
        } catch {
            if (!request.signal.aborted) status.textContent = "Could not load topics.";
        }
    }

    search.addEventListener("input", () => {
        pending?.abort();
        clearTimeout(debounce);
        page = 0;
        previous.hidden = next.hidden = true;
        debounce = setTimeout(load, 180);
    });
    previous.addEventListener("click", () => { page--; load(); });
    next.addEventListener("click", () => { page++; load(); });
    updateSelected();
    load();
})();
