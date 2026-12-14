(() => {
    const dialog = document.getElementById("idle-history-picker");
    if (!dialog) return;
    const form = dialog.querySelector("form");
    const query = dialog.querySelector("input[type=search]");
    const results = dialog.querySelector("[data-results]");
    const status = dialog.querySelector("[data-status]");
    const assign = form.querySelector("button[type=submit]");
    let pending;
    let scheduled;

    document.querySelectorAll("[data-assign-url]").forEach(button => button.addEventListener("click", () => {
        form.reset();
        form.action = button.dataset.assignUrl;
        form.elements.topicId.value = "";
        results.replaceChildren();
        assign.disabled = true;
        status.textContent = "";
        dialog.showModal();
        query.focus();
    }));
    dialog.querySelector("[data-close]").addEventListener("click", () => dialog.close());
    dialog.addEventListener("close", () => { clearTimeout(scheduled); pending?.abort(); });
    query.addEventListener("keydown", event => {
        if (event.key === "Enter" && !event.isComposing) event.preventDefault();
    });
    query.addEventListener("input", () => {
        clearTimeout(scheduled);
        pending?.abort();
        form.elements.topicId.value = "";
        assign.disabled = true;
        results.replaceChildren();
        status.textContent = "";
        const q = query.value.trim();
        if (!q) return;
        scheduled = setTimeout(async () => {
            const request = new AbortController();
            pending = request;
            try {
                const response = await fetch(dialog.dataset.search + "?" + new URLSearchParams({ q }), { signal: request.signal });
                if (!response.ok || response.redirected) throw new Error();
                const topics = await response.json();
                if (request.signal.aborted) return;
                if (!topics.length) status.textContent = dialog.dataset.empty;
                for (const topic of topics) {
                    const option = document.createElement("button");
                    option.type = "button";
                    option.className = "list-group-item list-group-item-action";
                    option.textContent = topic.name + " · " + topic.category;
                    option.addEventListener("click", () => {
                        form.elements.topicId.value = topic.id;
                        assign.disabled = false;
                        status.textContent = option.textContent;
                        assign.focus();
                    });
                    results.append(option);
                }
            } catch {
                if (!request.signal.aborted) status.textContent = dialog.dataset.error;
            }
        }, 160);
    });
    form.addEventListener("submit", () => { assign.disabled = true; });
})();
