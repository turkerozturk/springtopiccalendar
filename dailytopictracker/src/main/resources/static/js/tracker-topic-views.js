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
            document.getElementById("pivot-table")?.setAttribute("data-restoring-tags", "");
            window.location.replace(current);
            return;
        }
    }

    const table = document.getElementById("pivot-table");
    const upcomingFrom = table.dataset.trackerUpcomingFrom;
    if (upcomingFrom) {
        table.addEventListener("tracker-scope-changed", event => {
            const { stillUpcoming, predictionDate } = event.detail;
            const { trackerPredictionStart: predictionStart, trackerPredictionEnd: predictionEnd } = table.dataset;
            const includedPrediction = predictionEnd && predictionDate &&
                predictionDate >= predictionStart && predictionDate <= predictionEnd;
            const includedSchedule = event.target.closest("tr")?.dataset.includedSchedule === "true";
            if (stillUpcoming === false && !includedPrediction && !includedSchedule) window.location.reload();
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
        for (const button of filters.querySelectorAll('button[name="referenceStep"]')) {
            reference.addEventListener("input", () => {
                button.disabled = reference.value === (button.value === "-1" ? reference.min : reference.max);
            });
        }
        filters.addEventListener("formdata", ({ formData }) => {
            if (!reference.value || (!current.searchParams.has("referenceDate") && reference.value === reference.defaultValue)) {
                formData.delete("referenceDate");
            }
            // When the reference changes, follow its week unless the user also picked a new start.
            if (!filters.elements.through?.value
                && (!start.value || (reference.value !== reference.defaultValue && start.value === start.defaultValue))) {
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

    const fold = text => text.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("ı", "i");
    filters.querySelectorAll("[data-tracker-tag-search]").forEach(search => {
        const select = document.getElementById(search.getAttribute("aria-controls"));
        const options = [...select.options].map(option => ({ option, label: fold(option.textContent) }));
        search.hidden = false;

        function filterOptions() {
            const query = fold(search.value.trim());
            const selected = new Set(selectedTags(select));
            const visible = options.filter(({option, label}) => selected.has(option.value) || label.includes(query));
            select.replaceChildren(...visible.map(({option}) => option));
            for (const {option} of visible) option.selected = selected.has(option.value);
        }

        search.addEventListener("input", filterOptions);
        select.addEventListener("change", filterOptions);
        search.addEventListener("keydown", event => {
            if (event.key === "Enter") {
                event.preventDefault();
                select.focus();
            }
        });
    });

    const clear = document.getElementById("tracker-clear-tags");
    clear.hidden = false;
    clear.addEventListener("click", () => {
        include.selectedIndex = -1;
        exclude.selectedIndex = -1;
        filters.requestSubmit();
    });
})();
