(() => {
    function picker(root) {
        const topic = root.querySelector("[data-followup-topic]");
        const search = root.querySelector("[data-followup-search]");
        const matches = root.querySelector("[data-followup-matches]");
        const mode = root.querySelector("[data-followup-mode]");
        const days = root.querySelector("[data-followup-days]");
        const date = root.querySelector("[data-followup-date]");
        let request;
        let queued;
        function timing() {
            const fixed = mode.value === "fixed";
            days.disabled = days.parentElement.hidden = fixed;
            date.disabled = date.parentElement.hidden = !fixed;
        }

        mode.addEventListener("change", timing);
        search.addEventListener("input", () => {
            topic.value = "";
            queued && clearTimeout(queued);
            request?.abort();
            matches.replaceChildren();
            matches.hidden = true;
            const query = search.value.trim();
            if (!query) return;
            queued = setTimeout(async () => {
                const controller = new AbortController();
                request = controller;
                try {
                    const response = await fetch(root.dataset.search + "?" + new URLSearchParams({ q: query }),
                        { signal: controller.signal });
                    if (!response.ok) throw new Error();
                    const rows = await response.json();
                    if (controller.signal.aborted) return;
                    if (!rows.length) {
                        matches.textContent = "No matching topics.";
                    } else {
                        for (const row of rows) {
                            const button = document.createElement("button");
                            button.type = "button";
                            button.className = "list-group-item list-group-item-action text-break";
                            button.textContent = row.name + " · " + row.category;
                            button.addEventListener("click", () => {
                                topic.value = row.id;
                                search.value = row.name;
                                search.setCustomValidity("");
                                matches.hidden = true;
                                search.dispatchEvent(new Event("change", { bubbles: true }));
                            });
                            matches.append(button);
                        }
                    }
                    matches.hidden = false;
                } catch {
                    if (controller.signal.aborted) return;
                    matches.textContent = "Could not load topics.";
                    matches.hidden = false;
                }
            }, 175);
        });
        search.addEventListener("input", () => search.setCustomValidity(""));
        if (topic.name) {
            root.closest("form").addEventListener("submit", event => {
                if (topic.value && (date.disabled ? days.value : date.value)) return;
                event.preventDefault();
                const field = topic.value ? (date.disabled ? days : date) : search;
                field.setCustomValidity(topic.value ? "Enter the timing for this rule." : "Select a target topic from the results.");
                field.reportValidity();
                field.setCustomValidity("");
            });
        }
        timing();
        return () => ({ topicId: Number(topic.value) || null,
            days: days.disabled || !days.value ? null : days.valueAsNumber, date: date.disabled ? null : date.value || null });
    }

    document.querySelectorAll("[data-followup-destination]").forEach(picker);
    const dialog = document.getElementById("entry-followup-dialog");
    if (!dialog) return;
    const form = dialog.querySelector("form");
    const source = dialog.querySelector("[data-followup-source]");
    const rules = dialog.querySelector("[data-followup-rules]");
    const manual = dialog.querySelector("[data-followup-manual]");
    const add = dialog.querySelector("[data-followup-manual-add]");
    const preview = dialog.querySelector("[data-followup-preview]");
    const apply = dialog.querySelector("[data-followup-apply]");
    const plan = dialog.querySelector("[data-followup-plan]");
    const results = dialog.querySelector("[data-followup-results]");
    const status = dialog.querySelector("[data-followup-status]");
    const close = dialog.querySelector("[data-followup-close]");
    const rows = new Map();
    let approved;
    let loaded = false;
    let busy = false;
    let changed = 0;

    function format(date) {
        if (!date) return "No date";
        const [year, month, day] = date.split("-");
        return dialog.dataset.format.replace("yyyy", year).replace("MM", month).replace("dd", day);
    }

    function describe(entry) {
        source.textContent = entry.topicName + " · " + format(entry.date) + " (saved source entry)";
    }

    function controls() {
        close.disabled = busy;
        add.disabled = busy || !loaded;
        preview.disabled = busy || !loaded;
        apply.disabled = busy || !approved;
    }

    function invalidate() {
        ++changed;
        approved = null;
        plan.hidden = true;
        status.textContent = "";
        controls();
    }

    function showResults(entries, applied = false) {
        results.replaceChildren(...entries.map(row => {
            const item = document.createElement("li");
            item.className = "list-group-item px-1 text-break";
            const title = (row.topicName ?? "Missing topic") + " · " + format(row.date);
            if (applied) {
                const link = document.createElement("a");
                link.href = dialog.dataset.editBase + row.entryId + "?returnPage=entries";
                link.textContent = title;
                item.append(link);
                const tracker = new URL(dialog.dataset.tracker, location.href);
                tracker.searchParams.set("focusTopicId", row.topicId);
                tracker.searchParams.set("focusDate", row.date);
                const trackerLink = document.createElement("a");
                trackerLink.className = "btn btn-sm btn-outline-primary ms-2 my-1";
                trackerLink.href = tracker;
                trackerLink.textContent = "Show in tracker";
                item.append(trackerLink);
            } else {
                item.append(title);
            }
            const detail = document.createElement("div");
            detail.className = row.problem ? "small text-danger" : "small text-body-secondary";
            detail.textContent = row.problem ?? row.action;
            item.append(detail);
            return item;
        }));
        plan.hidden = false;
    }

    async function request(suffix, body) {
        const url = dialog.dataset.url + suffix;
        const response = body === undefined ? await fetch(url, { cache: "no-store" })
            : await window.dttSession.write(url, {
                method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body)
            });
        const data = await response.json();
        if (!response.ok) throw new Error(data.message ?? "Could not load the follow-ups.");
        return data;
    }

    async function run(action) {
        busy = true;
        status.textContent = "Working…";
        controls();
        try {
            await action();
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error, dialog);
            status.textContent = error.message || "Could not complete the action.";
        } finally {
            busy = false;
            controls();
        }
    }

    document.querySelectorAll("[data-followup-open]").forEach(button => button.addEventListener("click", () => {
        if (dialog.open) return;
        dialog.showModal();
        loaded = false;
        rules.replaceChildren();
        manual.replaceChildren();
        rows.clear();
        source.textContent = "";
        invalidate();
        void run(async () => {
            const data = await request("");
            describe(data.source);
            for (const rule of data.rules) {
                const label = document.createElement("label");
                label.className = "d-flex gap-2 text-break";
                const checkbox = document.createElement("input");
                checkbox.type = "checkbox";
                checkbox.className = "form-check-input";
                checkbox.dataset.rule = rule.id;
                checkbox.checked = true;
                const timing = rule.date ? format(rule.date) : rule.days + " days after the source";
                label.append(checkbox, rule.topicName + " · " + timing);
                rules.append(label);
            }
            if (!data.rules.length) rules.textContent = "No rules for this topic. Add a one-time follow-up below.";
            loaded = Boolean(data.source.date);
            status.textContent = loaded ? "" : "Save a date for the source entry first.";
        });
    }));

    add.addEventListener("click", () => {
        const row = dialog.querySelector("[data-followup-row]").content.firstElementChild.cloneNode(true);
        const read = picker(row.querySelector("[data-followup-destination]"));
        rows.set(row, read);
        row.querySelector("[data-followup-remove]").addEventListener("click", () => {
            rows.delete(row);
            row.remove();
            invalidate();
        });
        manual.append(row);
        row.querySelector("[data-followup-search]").focus();
        invalidate();
    });
    form.addEventListener("input", invalidate);
    form.addEventListener("change", invalidate);
    form.addEventListener("submit", event => event.preventDefault());
    close.addEventListener("click", () => dialog.close());
    dialog.addEventListener("cancel", event => { if (busy) event.preventDefault(); });
    preview.addEventListener("click", () => {
        approved = null;
        plan.hidden = true;
        const version = changed;
        const selection = { rules: [...rules.querySelectorAll("[data-rule]:checked")].map(node => Number(node.dataset.rule)),
            manual: [...rows.values()].map(read => read()) };
        void run(async () => {
            const draft = await request("/preview", selection);
            if (version !== changed) return;
            describe(draft.source);
            showResults(draft.rows);
            if (draft.ready) approved = { ...selection, revision: draft.revision };
            status.textContent = draft.ready ? "Review the plan and confirm it."
                : draft.rows.length ? "Correct or remove the blocked rows and preview again." : "Choose at least one follow-up.";
        });
    });
    apply.addEventListener("click", () => {
        const selection = approved;
        if (!selection) return;
        approved = null;
        void run(async () => {
            const result = await request("", selection);
            window.dttTrackerHighlights.remember(result.entries.filter(row => row.created)
                .map(row => ({ entryId: row.entryId })));
            showResults(result.entries, true);
            status.textContent = result.created + " entries created · " + result.linked + " links added · "
                + result.alreadyLinked + " already linked.";
        });
    });
})();
