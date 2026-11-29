(() => {
    const filters = document.getElementById("tracker-topic-filters");
    if (!filters) return;

    const tagFilter = window.dttTopicTagFilter;
    const current = new URL(window.location.href);
    const explicitTags = ["tags", "includeTag", "excludeTag"].some(name => current.searchParams.has(name));
    if (!explicitTags) {
        const saved = tagFilter.read();
        if (saved.include.length || saved.exclude.length) {
            tagFilter.appendParams(current.searchParams, saved);
            current.searchParams.set("tags", "1");
            current.searchParams.delete("page");
            window.location.replace(current);
            return;
        }
    }

    const table = document.getElementById("pivot-table");
    const upcomingFrom = table.dataset.trackerUpcomingFrom;
    if (upcomingFrom) {
        table.addEventListener("tracker-entry-deleted", event => {
            if (event.target.dataset.dateLocal >= upcomingFrom) window.location.reload();
        });
    }

    const include = filters.elements.includeTag;
    const exclude = filters.elements.excludeTag;
    const selectedTags = select => Array.from(select.selectedOptions, option => option.value);
    filters.addEventListener("submit", () => {
        tagFilter.write({ include: selectedTags(include), exclude: selectedTags(exclude) });
    });

    const clear = document.getElementById("tracker-clear-tags");
    clear.hidden = false;
    clear.addEventListener("click", () => {
        include.selectedIndex = -1;
        exclude.selectedIndex = -1;
        filters.requestSubmit();
    });
})();
