(() => {
    const all = -1, unplaced = -2;
    const length = run => run.end - run.start;
    const totalMs = runs => runs.reduce((n, run) => n + length(run), 0);

    // Same ordered cuts as EntrySplitPlan. Gaps are not part of the available duration.
    function preview(basis, mode, skip, amounts) {
        const saved = basis.durationSeconds ?? 0;
        const runs = mode === all ? basis.intervals : mode === unplaced ? [] : [basis.intervals[mode]];
        const recorded = totalMs(runs);
        const available = mode === all ? saved : mode === unplaced
            ? Math.max(0, saved - Math.floor(totalMs(basis.intervals) / 1000))
            : Math.min(saved, Math.floor(recorded / 1000));
        const used = amounts.reduce((n, seconds) => n + seconds, 0);
        const valid = [saved, skip, ...amounts].every(value => Number.isSafeInteger(value) && value >= 0)
            && skip <= Math.floor(recorded / 1000) && skip + used <= available;
        const shares = [];
        let offset = skip * 1000;
        if (valid) for (const seconds of amounts) {
            const pieces = [];
            const remaining = recorded - offset;
            const size = seconds > 0 && seconds >= Math.floor(remaining / 1000) ? remaining : seconds * 1000;
            let position = 0;
            for (const run of runs) {
                const from = Math.max(offset, position);
                const through = Math.min(offset + size, position + length(run));
                if (through > from) pieces.push({ start: run.start + (from - position), end: run.start + (through - position) });
                position += length(run);
                if (position >= offset + size) break;
            }
            offset += size;
            shares.push(pieces);
        }
        return { available, used, left: saved - used, free: available - skip - used, shares, valid };
    }

    if (typeof document === "undefined") {
        module.exports = { preview };
        return;
    }
    const dialog = document.getElementById("entry-split");
    if (!dialog) return;
    const get = name => dialog.querySelector("[data-" + name + "]");
    const query = get("query"), results = get("results"), more = get("more"), category = get("categories");
    const save = get("save"), edit = get("edit"), lines = get("lines"), selection = get("window");
    const first = get("skip-minutes"), second = get("skip-seconds");
    const scroll = dialog.querySelector(".split-scroll");
    const close = dialog.querySelector("footer [data-close]");
    const duration = seconds => window.dttDuration(seconds);
    let current;
    const mode = () => Number(selection.value);

    function readTime(minutes, seconds) {
        if (!minutes.validity.valid || !seconds.validity.valid) return NaN;
        return Number(minutes.value) * 60 + Number(seconds.value);
    }

    function range(run) {
        return current.format.format(run.start) + " \u2013 " + current.format.format(run.end);
    }

    function values() {
        const parts = current.parts.map(item => ({
            topicId: item.topicId, name: item.name, categoryId: item.categoryId,
            seconds: readTime(item.minutes, item.seconds)
        }));
        return { basis: current.source.basis, window: mode(), skip: readTime(first, second), parts,
            link: get("link").checked, done: get("done").checked };
    }

    function review() {
        const request = values();
        const p = preview(request.basis, request.window, request.skip, request.parts.map(part => part.seconds));
        const partial = request.window !== all || request.skip > 0;
        const warning = !p.valid ? "Check the times. Keep the total within the available duration."
            : current.source.running && p.used ? "Stop the source timer first or add untimed entries." : "";
        get("feedback").textContent = warning;
        get("used").textContent = Number.isSafeInteger(p.used) ? duration(p.used) : "\u2014";
        get("left").textContent = p.valid ? duration(p.left) : "\u2014";
        get("part-count").textContent = partial && p.valid ? " \u00b7 " + duration(p.free) + " available" : "";
        get("empty").hidden = current.parts.length !== 0;
        save.disabled = current.saving || !current.parts.length || Boolean(warning);
        current.parts.forEach((item, i) => {
            const seconds = request.parts[i].seconds;
            item.row.querySelector("[data-up]").disabled = i === 0;
            const pieces = p.shares[i] || [];
            const manual = seconds - Math.floor(totalMs(pieces) / 1000);
            const labels = pieces.map(range);
            if (manual > 0) labels.push(duration(manual) + " without clock times");
            item.row.querySelector("[data-preview]").textContent = !p.valid ? "" : !seconds
                ? "No time" : labels.join(" \u00b7 ");
        });
        return p;
    }

    function setTime(item, seconds) {
        item.minutes.value = Math.floor(seconds / 60);
        item.seconds.value = seconds % 60;
        review();
    }

    function updateChoices() {
        const ids = new Set(current.parts.map(p => String(p.topicId)));
        results.querySelectorAll("button").forEach(b => b.disabled = ids.has(b.dataset.match));
        const name = query.value.trim();
        get("create").hidden = !name || current.exact;
        get("new").textContent = "+ New topic \u201c" + name + "\u201d";
        get("new").disabled = !category.value || current.parts.some(p => p.name?.toLowerCase() === name.toLowerCase());
    }

    function add(part, label) {
        if (current.parts.length >= 20) {
            get("feedback").textContent = "Save these 20 topics before adding more.";
            return;
        }
        const row = get("line").content.firstElementChild.cloneNode(true);
        const item = { ...part, row, minutes: row.querySelector("[data-minutes]"), seconds: row.querySelector("[data-seconds]") };
        row.querySelector("[data-name]").textContent = label;
        const untimed = !current.source.basis.durationSeconds || current.source.running;
        row.querySelector("[data-amount]").hidden = untimed;
        row.querySelector("[data-up]").hidden = untimed;
        row.addEventListener("input", review);
        row.addEventListener("click", event => {
            const button = event.target.closest("button");
            if (!button) return;
            const i = current.parts.indexOf(item);
            if (button.hasAttribute("data-remove")) {
                current.parts.splice(i, 1);
                row.remove();
                updateChoices();
            } else if (button.hasAttribute("data-up") && i > 0) {
                current.parts.splice(i, 1);
                current.parts.splice(i - 1, 0, item);
                lines.insertBefore(row, row.previousElementSibling);
            } else if (button.hasAttribute("data-zero")) {
                setTime(item, 0);
            } else if (button.hasAttribute("data-rest")) {
                const other = current.parts.filter(p => p !== item).reduce((n, p) => n + readTime(p.minutes, p.seconds), 0);
                const remainder = review().available - readTime(first, second) - other;
                if (Number.isSafeInteger(remainder)) setTime(item, Math.max(0, remainder));
            } else if (button.dataset.add) {
                setTime(item, (readTime(item.minutes, item.seconds) || 0) + Number(button.dataset.add) * 60);
            }
            review();
        });
        current.parts.push(item);
        lines.append(row);
        updateChoices();
        review();
        if (!untimed) {
            item.minutes.focus({ preventScroll: true });
            item.minutes.select();
        }
        row.scrollIntoView({ block: "nearest" });
    }

    async function read(url, signal) {
        const response = await fetch(url, { signal, cache: "no-store", redirect: "error" });
        if (!response.ok) {
            const error = await response.json().catch(() => null);
            throw new Error(error?.message || "Could not load the entry. Try again.");
        }
        return response.json();
    }

    async function lookup(page = 0) {
        const state = current;
        state.lookup?.abort();
        const request = state.lookup = new AbortController();
        const q = query.value.trim();
        more.hidden = true;
        if (!page) {
            state.exact = false;
            results.textContent = "Finding topics\u2026";
            get("create").hidden = true;
        }
        try {
            const data = await read(state.url + "/topics?" + new URLSearchParams({ q, page }), request.signal);
            if (current !== state || state.lookup !== request || query.value.trim() !== q) return;
            if (!page) results.replaceChildren();
            for (const choice of data.choices) {
                const button = document.createElement("button");
                button.type = "button";
                button.className = "btn btn-sm";
                button.dataset.match = choice.id;
                const name = document.createElement("strong");
                name.textContent = choice.name;
                const info = document.createElement("small");
                info.className = "d-block text-body-secondary";
                info.textContent = [choice.category, ...choice.common.map(tag => "#" + tag),
                    choice.existing ? "Has entry" : ""].filter(Boolean).join(" \u00b7 ");
                button.append(name, info);
                button.addEventListener("click", () => add({ topicId: choice.id }, choice.name + " \u00b7 " + choice.category));
                results.append(button);
                if (choice.name.toLowerCase() === q.toLowerCase()) state.exact = true;
            }
            if (!results.childElementCount) results.textContent = "No other matching topics.";
            state.page = page;
            more.hidden = !data.more;
            updateChoices();
        } catch (error) {
            if (current === state && !request.signal.aborted) results.textContent = "Could not load topics. Try another search.";
        }
    }
    query.addEventListener("input", () => {
        clearTimeout(current.debounce);
        current.lookup?.abort();
        get("create").hidden = more.hidden = true;
        results.textContent = "Finding topics\u2026";
        current.debounce = setTimeout(lookup, 200);
    });
    more.addEventListener("click", () => lookup(current.page + 1));
    category.addEventListener("change", updateChoices);
    get("new").addEventListener("click", () => {
        const name = query.value.trim();
        if (!name || !category.value) return;
        add({ name, categoryId: Number(category.value) }, name + " \u00b7 new topic");
    });
    first.addEventListener("input", review);
    second.addEventListener("input", review);
    selection.addEventListener("change", () => {
        first.value = second.value = 0;
        get("offset").hidden = mode() === unplaced;
        review();
    });

    function showSource(state) {
        const source = state.source, basis = source.basis, runs = basis.intervals;
        const saved = basis.durationSeconds ?? 0;
        const recorded = Math.floor(totalMs(runs) / 1000);
        const dates = new Set(runs.flatMap(run => [run.start, run.end]).map(ms =>
            new Intl.DateTimeFormat("en-CA", { timeZone: source.zone }).format(ms)));
        state.format = new Intl.DateTimeFormat("en-GB", {
            timeZone: source.zone, hour: "2-digit", minute: "2-digit", second: "2-digit", hourCycle: "h23",
            ...(dates.size > 1 ? { day: "2-digit", month: "short" } : {})
        });
        get("source").textContent = source.name + " \u00b7 " + basis.date;
        get("shared").textContent = source.tags.length ? "Shared tags first \u00b7 " + source.tags.map(t => "#" + t).join(" ")
            : "Topics in this category appear first.";
        get("saved").textContent = duration(saved);
        selection.replaceChildren(new Option("All saved time \u00b7 " + duration(saved), all));
        const clicked = Number(state.button.dataset.runStart);
        let chosen = all;
        runs.forEach((run, i) => {
            const label = range(run) + " \u00b7 " + duration(Math.floor(length(run) / 1000));
            selection.add(new Option(label, i));
            if (run.start <= clicked && clicked < run.end &&
                    (chosen === all || (run.start === clicked && run.end === Number(state.button.dataset.runEnd)))) chosen = i;
        });
        if (saved > recorded && recorded) {
            selection.add(new Option("Without clock times \u00b7 " + duration(saved - recorded), unplaced));
        }
        selection.value = String(chosen);
        get("run-settings").hidden = !runs.length || !saved || source.running;
        get("allocation-heading").textContent = saved && !source.running ? "Allocate time" : "Selected topics";
        get("allocation-hint").hidden = !saved || source.running;
        get("offset").hidden = false;
        first.value = second.value = 0;
        get("explanation").textContent = !saved ? "There is no saved time. You can still add detail entries."
            : !runs.length ? "Only a total was saved. Details will have durations without clock times."
            : "Shares follow row order and skip breaks \u00b7 " + source.zone
                + (recorded < saved ? ". Some time has no clock interval."
                    : recorded > saved ? ". Recorded intervals exceed the saved total. Only the saved time can move." : "");
        if (source.running) get("explanation").textContent += " A timer is running. You can add untimed entries.";
        category.replaceChildren(...state.categories.map(c =>
            new Option([c.group, c.name].filter(Boolean).join(" / "), c.id, false, c.id === source.categoryId)));
        get("loading").hidden = true;
        edit.hidden = false;
        review();
        lookup();
        query.focus({ preventScroll: true });
    }

    function changedForm(state) {
        const form = state.button.closest("form.entry-form-card");
        if (!form) return false;
        const fields = form.elements, basis = state.source.basis;
        return fields.durationSeconds.value !== fields.durationOriginal.value
            || fields.durationCount.value !== fields.durationCountOriginal.value
            || String(basis.durationSeconds ?? "") !== fields.durationOriginal.value
            || form.querySelector("#entry-date").value !== basis.date
            || fields.namedItem("topic.id").value !== String(basis.topicId);
    }

    async function open(button) {
        if (current || !button.dataset.splitEntry) return;
        const id = button.dataset.splitEntry;
        const state = current = { id, button, url: dialog.dataset.entries + "/" + id + "/split",
            parts: [], load: new AbortController(), saving: false, saved: false };
        get("loading").hidden = false;
        edit.hidden = get("success").hidden = true;
        edit.disabled = false;
        get("create").hidden = true;
        get("done").checked = false;
        get("link").checked = true;
        close.textContent = "Cancel";
        save.disabled = true;
        save.hidden = false;
        get("source").textContent = query.value = get("feedback").textContent = "";
        lines.replaceChildren();
        results.replaceChildren();
        // Keep focus inside an existing Bootstrap modal or native note viewer.
        (button.closest("dialog[open], .modal.show") || document.body).append(dialog);
        dialog.showModal();
        scroll.scrollTop = 0;
        try {
            [state.source, state.categories] = await Promise.all([
                read(state.url, state.load.signal), read(dialog.dataset.categories, state.load.signal)
            ]);
            if (current !== state) return;
            if (changedForm(state)) throw new Error("Save or refresh changes to the date, topic or time before splitting.");
            showSource(state);
        } catch (error) {
            if (current !== state) return;
            get("loading").hidden = true;
            get("feedback").textContent = error.message;
        }
    }

    function receipt(state, result) {
        state.saved = true;
        edit.hidden = save.hidden = true;
        get("success").hidden = false;
        close.textContent = "Done";
        get("receipt").replaceChildren(...result.details.map(part => {
            const a = document.createElement("a");
            a.href = dialog.dataset.entries + "/edit/" + part.entryId;
            a.target = "_blank";
            a.rel = "noopener";
            a.textContent = part.name + " \u00b7 " + (part.seconds ? "+" + duration(part.seconds) : "No time added")
                + (part.created ? " \u00b7 New entry" : " \u00b7 Existing entry");
            return a;
        }));
        get("kept").textContent = state.source.name + " \u00b7 " + duration(result.durationSeconds ?? 0) + " left";
        for (const value of document.querySelectorAll('[data-split-duration="' + result.entryId + '"]')) {
            value.textContent = duration(result.durationSeconds ?? 0);
        }
        scroll.scrollTop = 0;
        close.focus();
        document.dispatchEvent(new CustomEvent("entry-split-saved", { detail: result }));
    }

    save.addEventListener("click", async () => {
        const state = current;
        if (state.saving || state.saved) return;
        review();
        if (save.disabled) return;
        const data = values();
        state.saving = edit.disabled = save.disabled = true;
        dialog.querySelectorAll("[data-close]").forEach(b => b.disabled = true);
        get("feedback").textContent = "";
        try {
            const response = await window.dttSession.write(state.url, {
                method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(data)
            });
            const result = await response.json();
            if (!response.ok) {
                save.disabled = false;
                get("feedback").textContent = result.message || "Could not save details. Review your choices.";
                return;
            }
            receipt(state, result);
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) {
                window.dttSession.notice(error, dialog);
                save.disabled = false;
            } else {
                get("feedback").textContent = "Could not confirm the save. Check the entry before trying again.";
                state.uncertain = true;
            }
        } finally {
            state.saving = false;
            edit.disabled = Boolean(state.uncertain);
            dialog.querySelectorAll("[data-close]").forEach(b => b.disabled = false);
        }
    });

    function canClose() {
        return !current.saving && (current.saved || !current.parts.length || confirm("Close without saving these details?"));
    }
    dialog.addEventListener("keydown", event => event.stopPropagation());
    dialog.addEventListener("cancel", event => { if (!canClose()) event.preventDefault(); });
    dialog.querySelectorAll("[data-close]").forEach(b => b.addEventListener("click", () => {
        if (canClose()) dialog.close();
    }));
    dialog.addEventListener("close", () => {
        const state = current;
        current = null;
        clearTimeout(state.debounce);
        state.load.abort();
        state.lookup?.abort();
        document.body.append(dialog);
        state.button.focus({ preventScroll: true });
        if (state.saved && state.button.hasAttribute("data-reload-split")) location.reload();
    });
    window.addEventListener("beforeunload", event => {
        if (current && !current.saved && current.parts.length) {
            event.preventDefault();
            event.returnValue = "";
        }
    });
    document.addEventListener("click", event => {
        const button = event.target.closest("button[data-split-entry]");
        if (button) open(button);
    });
})();
