(() => {
    const categoryDialog = document.getElementById("tracker-category-dialog");
    document.querySelectorAll("[data-tracker-category-open]").forEach(link => link.addEventListener("click", event => {
        if (event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey
            || typeof categoryDialog?.showModal !== "function") return;
        event.preventDefault();
        categoryDialog.querySelector("#tracker-category-title").textContent = link.dataset.categoryName;
        categoryDialog.querySelector("[data-category-group]").textContent = link.dataset.groupName;
        categoryDialog.querySelector("[data-category-archived-label]").hidden = link.dataset.categoryArchived !== "true";
        categoryDialog.querySelector("[data-category-tracker]").href = link.href;
        categoryDialog.querySelector("[data-category-group-report]").href = link.dataset.categoryReport;
        categoryDialog.querySelector("[data-category-settings]").href = link.dataset.categoryEdit;
        categoryDialog.showModal();
    }));

    const criteria = document.querySelector("[data-upcoming-criteria]");
    if (!criteria) return;
    const form = criteria.closest("form");
    const category = form.elements.categoryId;
    const topics = form.elements.topicIds;
    const hint = document.getElementById("upcoming-topic-hint");
    const categorySearch = criteria.querySelector('[data-option-search="upcoming-category"]');
    const topicSearch = criteria.querySelector('[data-option-search="upcoming-topics"]');
    const start = form.elements.from;
    const end = form.elements.through;
    let topicRequest;

    const fold = text => text.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("ı", "i");
    function filterOptions(search, select) {
        const query = fold(search.value.trim());
        for (const option of select.options) {
            option.hidden = Boolean(option.value) && !option.selected && !fold(option.text).includes(query);
        }
    }
    for (const [search, select] of [[categorySearch, category], [topicSearch, topics]]) {
        search.addEventListener("input", () => filterOptions(search, select));
        select.addEventListener("change", () => filterOptions(search, select));
        search.addEventListener("keydown", event => {
            if (event.key !== "Enter") return;
            event.preventDefault();
            select.focus();
        });
    }

    async function loadTopics() {
        topicRequest?.abort();
        topics.replaceChildren();
        topicSearch.value = "";
        topics.disabled = true;
        if (!category.value) {
            hint.textContent = "Choose a category to pick topics.";
            return;
        }
        hint.textContent = "Loading topics…";
        const request = new AbortController();
        topicRequest = request;
        const url = new URL(criteria.dataset.topicsUrl, location.href);
        url.searchParams.set("categoryId", category.value);
        try {
            const response = await fetch(url, { signal: request.signal });
            if (!response.ok) throw new Error();
            const items = await response.json();
            if (request.signal.aborted) return;
            topics.replaceChildren(...items.map(item => new Option(item.name, item.id)));
            filterOptions(topicSearch, topics);
            topics.disabled = items.length === 0;
            hint.textContent = items.length ? "No selection includes every topic in the category." : "This category has no topics.";
        } catch {
            if (!request.signal.aborted) hint.textContent = "Could not load topics. Select the category again to retry.";
        }
    }
    category.addEventListener("change", loadTopics);

    function validateDates() {
        start.required = !!end.value;
        end.min = start.value || "0001-01-01";
        const first = start.valueAsNumber;
        const last = end.valueAsNumber;
        end.setCustomValidity(Number.isFinite(first) && Number.isFinite(last) && last - first >= 366 * 86400000
            ? "Choose a range of at most 366 days." : "");
    }
    end.addEventListener("input", () => {
        if (end.value && !start.value) start.value = criteria.dataset.defaultStart;
        validateDates();
    });
    start.addEventListener("input", validateDates);
    validateDates();

    criteria.querySelector("[data-clear-criteria]").addEventListener("click", () => {
        category.value = "";
        categorySearch.value = "";
        category.dispatchEvent(new Event("change"));
        end.value = "";
        form.elements.minimumEntries.value = "0";
        criteria.querySelectorAll('[name="statuses"]').forEach(status => { status.checked = false; });
        validateDates();
        form.requestSubmit();
    });
})();
