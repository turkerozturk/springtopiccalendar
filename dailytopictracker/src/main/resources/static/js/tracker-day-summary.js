(() => {
    const table = document.getElementById("pivot-table");
    const dialog = document.getElementById("entriesModal");
    if (!table || !dialog) return;
    const modal = bootstrap.Modal.getOrCreateInstance(dialog);
    const content = dialog.querySelector(".modal-content");
    const loadingMarkup = content.innerHTML;
    let pending;
    let trigger;

    table.addEventListener("click", async event => {
        const opener = event.target.closest("[data-day-summary]");
        if (!opener || pending) return;
        trigger = opener;
        content.innerHTML = loadingMarkup;
        modal.show();
        const topicIds = [...table.tBodies[0].querySelectorAll("tr[data-tracker-topic-id]:not([hidden])")]
            .map(row => row.dataset.trackerTopicId);
        const status = content.querySelector("[data-day-summary-loading]");
        if (!topicIds.length) {
            status.textContent = "No topics match the tracker filters.";
            return;
        }

        const request = new AbortController();
        pending = request;
        const url = new URL(dialog.dataset.summaryUrl, location.href);
        url.searchParams.set("day", opener.dataset.daySummary);
        url.searchParams.set("topicIds", topicIds.join(","));
        try {
            const response = await fetch(url, { signal: request.signal, cache: "no-store" });
            if (!response.ok || response.redirected) throw new Error("Could not load daily entries");
            const html = await response.text();
            if (!request.signal.aborted) {
                content.innerHTML = html;
                modal.handleUpdate();
                content.querySelector(".btn-close").focus();
            }
        } catch {
            if (!request.signal.aborted) status.textContent = "Could not load daily entries. Close this window and try again.";
        } finally {
            if (pending === request) pending = null;
        }
    });

    dialog.addEventListener("click", async event => {
        if (!event.target.closest("[data-day-summary-copy]")) return;
        const lines = [...content.querySelectorAll("thead tr, tbody tr:not([data-day-summary-empty])")]
            .map(row => [...row.cells].map(cell => (cell.querySelector("[data-day-time]") || cell).innerText.trim().replace(/\s*\n\s*/g, " ")).join("\t"));
        lines.push("Sum of entry times\t\t" + content.querySelector("[data-day-summary-total]").textContent);
        lines.push("Known intervals only (overlaps counted once)\t\t" +
            content.querySelector("[data-day-summary-recorded]").textContent);
        const feedback = content.querySelector("[data-day-summary-feedback]");
        try {
            await navigator.clipboard.writeText(lines.join("\n"));
            feedback.textContent = "Table copied.";
        } catch {
            feedback.textContent = "Could not copy the table.";
        }
        feedback.hidden = false;
    });

    document.addEventListener("entry-split-saved", () => {
        if (dialog.classList.contains("show") && trigger) trigger.click();
    });
    dialog.addEventListener("hide.bs.modal", () => {
        pending?.abort();
        pending = null;
    });
    dialog.addEventListener("hidden.bs.modal", () => trigger?.focus({ preventScroll: true }));
})();
