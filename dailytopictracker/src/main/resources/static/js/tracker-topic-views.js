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

    const controls = document.getElementById("tracker-controls-details");
    if (controls) {
        const storageKey = "dtt.tracker.upcoming.controlsOpen";
        try {
            controls.open = localStorage.getItem(storageKey) === "true";
        } catch {
            // The disclosure still works when storage is unavailable.
        }
        controls.addEventListener("toggle", () => {
            try {
                localStorage.setItem(storageKey, String(controls.open));
            } catch {
                // The current page keeps its state.
            }
        });

        const reference = filters.elements.referenceDate;
        const start = filters.elements.from;
        filters.addEventListener("formdata", ({ formData }) => {
            if (!reference.value || (!current.searchParams.has("referenceDate") && reference.value === reference.defaultValue)) {
                formData.delete("referenceDate");
            }
            // When the reference changes, follow its week unless the user also picked a new start.
            if (!start.value || (reference.value !== reference.defaultValue && start.value === start.defaultValue)) {
                formData.delete("from");
            }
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
