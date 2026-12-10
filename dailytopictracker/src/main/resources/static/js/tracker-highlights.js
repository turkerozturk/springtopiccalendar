(() => {
    const key = "dtt.tracker.recent.entries";
    const lifetime = 5 * 60 * 1000;

    function read() {
        try {
            return JSON.parse(sessionStorage.getItem(key) ?? "[]").filter(item => item.until > Date.now());
        } catch {
            return [];
        }
    }

    function write(items) {
        try {
            sessionStorage.setItem(key, JSON.stringify(items));
        } catch {
            // Highlights can still be shown on the current page when storage is disabled.
        }
    }

    function paint(row, cell, until = Date.now() + lifetime) {
        const elements = [row.querySelector(".left-frozen-topic"), cell].filter(Boolean);
        elements.forEach(element => element.classList.add("tracker-recent-entry"));
        setTimeout(() => elements.forEach(element => element.classList.remove("tracker-recent-entry")),
            Math.max(0, until - Date.now()));
    }

    window.dttTrackerHighlights = {
        remember(items) {
            const until = Date.now() + lifetime;
            write([...read(), ...items.map(item => ({ ...item, until }))].slice(-100));
        },
        paint
    };

    document.addEventListener("DOMContentLoaded", () => {
        const table = document.getElementById("pivot-table");
        if (!table || table.hasAttribute("data-restoring-tags")) return;
        const remaining = read().filter(item => {
            const cell = item.entryId != null
                ? table.querySelector(`[data-entry-id="${CSS.escape(String(item.entryId))}"]`)
                : table.querySelector(`[data-topic-id="${CSS.escape(String(item.topicId))}"][data-date-local="${CSS.escape(item.date)}"]`);
            if (!cell) return true;
            const row = cell.closest("tr[data-tracker-topic-id]");
            if (!row) return true;
            paint(row, cell, item.until);
            return false;
        });
        write(remaining);

        const params = new URL(location.href).searchParams;
        if (params.has("focusDate") && params.has("focusTopicId")) {
            const topic = CSS.escape(params.get("focusTopicId"));
            const date = CSS.escape(params.get("focusDate"));
            const destination = table.querySelector(`[data-topic-id="${topic}"][data-date-local="${date}"]`);
            if (destination) requestAnimationFrame(() => destination.scrollIntoView({ block: "nearest", inline: "center" }));
        }
    }, { once: true });
})();
