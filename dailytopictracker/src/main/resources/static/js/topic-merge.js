(() => {
    const form = document.getElementById("topic-merge-selection");
    const review = document.getElementById("topic-merge-review-title")?.closest("section");
    const invalidate = () => review?.classList.add("d-none");
    form.addEventListener("change", event => {
        if (event.target.matches("[data-topic-id], input[type=date]")) invalidate();
    });

    for (const picker of form.querySelectorAll("[data-topic-merge-picker]")) {
        const query = picker.querySelector("[data-topic-search]");
        const status = picker.querySelector("[data-topic-search-status]");
        const results = picker.querySelector("[data-topic-search-results]");
        const id = picker.querySelector("[data-topic-id]");
        const selected = picker.querySelector("[data-topic-selected]");
        let pending;
        let timer;

        id.addEventListener("input", () => {
            selected.textContent = "";
            invalidate();
        });
        query.addEventListener("keydown", event => {
            if (event.key === "Enter") event.preventDefault();
        });
        query.addEventListener("input", () => {
            clearTimeout(timer);
            pending?.abort();
            results.replaceChildren();
            const text = query.value.trim();
            status.textContent = text ? "Searching…" : "";
            if (!text) return;
            const request = new AbortController();
            pending = request;
            timer = setTimeout(async () => {
                try {
                    const response = await fetch(form.dataset.searchUrl + "?" + new URLSearchParams({ q: text }),
                        { signal: request.signal });
                    if (!response.ok || response.redirected) throw new Error();
                    const topics = await response.json();
                    if (request.signal.aborted) return;
                    status.textContent = topics.length ? "" : "No matching topics.";
                    for (const topic of topics) {
                        const choice = document.createElement("button");
                        choice.type = "button";
                        choice.className = "list-group-item list-group-item-action text-break";
                        choice.textContent = topic.name + " · " + topic.categoryName + " · #" + topic.id;
                        choice.addEventListener("click", () => {
                            id.value = topic.id;
                            selected.textContent = topic.name + " · " + topic.categoryName;
                            query.value = "";
                            results.replaceChildren();
                            invalidate();
                            id.focus();
                        });
                        results.append(choice);
                    }
                } catch {
                    if (!request.signal.aborted) status.textContent = "Could not search topics.";
                }
            }, 180);
        });
    }
})();
