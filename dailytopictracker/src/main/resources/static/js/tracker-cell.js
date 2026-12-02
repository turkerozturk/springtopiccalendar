(() => {
    const container = document.querySelector("[data-tracker-entry-container]");
    if (!container) return;

    const dialog = document.getElementById("statusModal");
    const modal = bootstrap.Modal.getOrCreateInstance(dialog);
    const title = document.getElementById("statusModalTitle");
    const form = document.getElementById("tracker-cell-note-form");
    const editor = document.getElementById("tracker-cell-note");
    const save = document.getElementById("tracker-cell-note-save");
    const newline = document.getElementById("tracker-cell-note-newline");
    const remove = document.getElementById("tracker-cell-delete");
    const message = document.getElementById("tracker-cell-message");
    const edit = dialog.querySelector(".edit-btn");
    const preview = dialog.querySelector(".note-read-btn");
    const statusButtons = dialog.querySelectorAll(".status-btn");
    const csrfName = document.querySelector('meta[name="_csrf_header"]').content;
    const csrfToken = document.querySelector('meta[name="_csrf"]').content;
    let active;
    let moving = false;

    const animationPreference = document.querySelector("[data-tracker-animate]");
    if (animationPreference) {
        const key = "dtt.tracker.animate";
        try {
            animationPreference.checked = localStorage.getItem(key) !== "off";
        } catch {
            // Use the default if storage is unavailable.
        }
        container.dataset.trackerMotion = animationPreference.checked ? "on" : "off";
        animationPreference.addEventListener("change", () => {
            const motion = animationPreference.checked ? "on" : "off";
            container.dataset.trackerMotion = motion;
            try {
                localStorage.setItem(key, motion);
            } catch {
                // Keep the setting on this page.
            }
        });
    }

    function updateEditor() {
        const lines = editor.value.split("\n").length;
        editor.rows = Math.min(lines, 5);
        editor.wrap = lines === 1 ? "off" : "soft";
    }

    function showMessage(text, isError = false) {
        message.textContent = text;
        message.classList.toggle("text-danger", isError);
        message.hidden = !text;
    }

    function syncControls() {
        const locked = active.pending || active.closing;
        editor.disabled = !active.noteReady || locked;
        newline.disabled = editor.disabled;
        const noteChanged = active.entryId ? editor.value !== active.originalNote : Boolean(editor.value.trim());
        save.disabled = editor.disabled || (!noteChanged && active.selectedStatus === active.originalStatus);
        remove.hidden = !active.entryId;
        remove.disabled = locked;
        preview.disabled = !active.entryId || locked;
        edit.disabled = locked;
        statusButtons.forEach(button => {
            button.disabled = locked || !active.noteReady;
            button.setAttribute("aria-pressed", String(Number(button.dataset.status) === active.selectedStatus));
        });
    }

    function fillEditor(text) {
        editor.value = text;
        updateEditor();
        const end = editor.value.length;
        editor.setSelectionRange(end, end);
        editor.scrollTop = editor.scrollHeight;
        editor.scrollLeft = editor.scrollWidth;
    }

    function request(url, method = "GET", data) {
        return $.ajax({
            url,
            method,
            dataType: "json",
            cache: false,
            headers: { [csrfName]: csrfToken },
            contentType: "application/json",
            data: data === undefined ? undefined : JSON.stringify(data),
            timeout: 15000
        });
    }

    function entryUrl(path, params) {
        return path + "?" + new URLSearchParams(params);
    }

    function pivotReturnParams() {
        const browseReturn = container.dataset.trackerReturn;
        return browseReturn ? { returnPage: "trackerTopics", browseReturn } : { returnPage: "pivottable" };
    }

    function noteSymbol(cell) {
        const symbol = document.createElement("span");
        symbol.className = "tracker-note-symbol";
        symbol.setAttribute("aria-hidden", "true");
        const source = cell.closest("tr").querySelector(".left-frozen-topic .dtt-icon-glyph");
        const glyph = source ? source.cloneNode(true) : document.createElement("i");
        if (!source) glyph.className = "fa-brands fa-readme";
        if (glyph.classList.contains("dtt-material-icon")) {
            glyph.dataset.ligature = glyph.textContent;
            glyph.textContent = "";
        }
        symbol.append(glyph);
        return symbol;
    }

    function paintPrediction(cell, predictionDate) {
        const predicted = predictionDate === cell.dataset.dateLocal;
        if (predicted) cell.dataset.trackerPredicted = "true";
        else delete cell.dataset.trackerPredicted;

        if (cell.classList.contains("pivot-table-entry-cell") && !cell.dataset.entryId) {
            cell.classList.toggle("status-3", predicted);
            if (predicted) cell.dataset.oldStatus = "3";
            else delete cell.dataset.oldStatus;
        }
        return predicted;
    }

    function paintCell(cell, entry, predictionDate, stats, notify = true) {
        if (cell.classList.contains("day-tracker-topic")) {
            if (entry) {
                cell.dataset.entryId = entry.id;
                cell.dataset.oldStatus = entry.status;
            } else {
                delete cell.dataset.entryId;
                delete cell.dataset.oldStatus;
            }
            const predicted = paintPrediction(cell, predictionDate);
            cell.dispatchEvent(new CustomEvent("day-tracker-entry-updated", { bubbles: true, detail: { entry, predicted } }));
            return;
        }

        const link = document.createElement("span");
        link.className = "fake-link";
        const { topicId, categoryId, dateLocal } = cell.dataset;
        cell.classList.remove("status-0", "status-1", "status-2", "status-3");

        if (entry) {
            cell.dataset.entryId = entry.id;
            cell.dataset.oldStatus = entry.status;
            cell.classList.add("status-" + entry.status);
            link.dataset.href = entryUrl(dialog.dataset.entryEditUrl + "/" + entry.id, { categoryId, ...pivotReturnParams() });
            const content = document.createElement("span");
            content.title = "Entry ID: " + entry.id;
            content.textContent = "\u00a0";
            if (entry.hasNote) {
                content.className = "entry-with-content";
                content.append(noteSymbol(cell));
            }
            link.append(content);
            cell.replaceChildren(link, document.createElement("br"));
        } else {
            delete cell.dataset.entryId;
            delete cell.dataset.oldStatus;
            link.dataset.href = entryUrl(dialog.dataset.entryNewUrl, { topicId, dateYmd: dateLocal, categoryId, ...pivotReturnParams() });
            link.title = "Add New Entry";
            link.classList.add("add-new-entry");
            link.textContent = "+";
            cell.replaceChildren(link);
        }
        cell.closest("tr").querySelectorAll(".pivot-table-entry-cell")
            .forEach(dayCell => paintPrediction(dayCell, predictionDate));
        if (notify) notifyRow(cell, stats);
    }

    function notifyRow(cell, stats) {
        cell.dispatchEvent(new CustomEvent("tracker-status-updated", { bubbles: true, detail: stats }));
    }

    function rangeData() {
        const { trackerRangeStart, trackerRangeEnd } = container.dataset;
        return trackerRangeStart ? { rangeStart: trackerRangeStart, rangeEnd: trackerRangeEnd } : {};
    }

    function cellData() {
        const { topicId, dateLocal } = active.cell.dataset;
        return { entryId: active.entryId, topicId, localDate: dateLocal };
    }

    function closeDialog() {
        active.closing = true;
        syncControls();
        if (active.shown) modal.hide();
    }

    async function mutate(action, errorText) {
        active.pending = true;
        syncControls();
        showMessage("");
        try {
            await action();
        } catch (error) {
            const detail = error.status === 409 ? "This cell has changed. Refresh the Tracker and try again." : errorText;
            showMessage(detail, true);
            return;
        } finally {
            active.pending = false;
            syncControls();
        }
        closeDialog();
    }

    container.addEventListener("click", async event => {
        const cell = event.target.closest(".pivot-table-entry-cell, .day-tracker-topic");
        if (!cell || active || moving) return;

        const entryId = cell.dataset.entryId ?? null;
        const status = entryId ? Number(cell.dataset.oldStatus ?? 0) : null;
        const opened = { cell, entryId, noteReady: !entryId, originalNote: "",
            originalStatus: status, selectedStatus: status, pending: false, shown: false, closing: false, focusAtEnd: false };
        active = opened;
        title.textContent = cell.querySelector("[data-topic-name]")?.textContent
            || cell.closest("tr")?.dataset.trackerTopic || "Entry";
        title.title = title.textContent;
        dialog.querySelectorAll("[data-day-link]").forEach(link => {
            link.href = cell.dataset[link.dataset.dayLink];
        });
        fillEditor("");
        showMessage(entryId ? "Loading note…" : "");
        syncControls();
        modal.show();

        if (!entryId) return;
        try {
            const entry = await request(dialog.dataset.cellUrl + "/" + entryId);
            if (active !== opened || opened.closing) return;
            opened.noteReady = true;
            opened.originalStatus = opened.selectedStatus = entry.status ?? 0;
            fillEditor(entry.content);
            opened.originalNote = editor.value;
            opened.focusAtEnd = Boolean(editor.value);
            showMessage("");
        } catch {
            if (active !== opened || opened.closing) return;
            showMessage("Could not load the note. Reopen the cell to try again.", true);
        }
        syncControls();
    });

    dialog.addEventListener("shown.bs.modal", () => {
        active.shown = true;
        if (active.closing) modal.hide();
    });
    dialog.addEventListener("hide.bs.modal", event => {
        if (active?.pending) {
            event.preventDefault();
        } else if (active) {
            active.closing = true;
        }
    });
    dialog.addEventListener("hidden.bs.modal", () => {
        const cell = active?.cell;
        active = null;
        if (cell?.classList.contains("day-tracker-topic")) cell.focus({ preventScroll: true });
    });

    editor.addEventListener("focus", () => {
        if (!active?.focusAtEnd) return;
        const opened = active;
        opened.focusAtEnd = false;
        requestAnimationFrame(() => {
            if (active !== opened || document.activeElement !== editor
                    || editor.selectionStart !== editor.selectionEnd) return;
            const end = editor.value.length;
            editor.setSelectionRange(end, end);
        });
    });
    editor.addEventListener("input", () => {
        updateEditor();
        syncControls();
    });
    newline.addEventListener("click", () => {
        editor.setRangeText("\n", editor.selectionStart, editor.selectionEnd, "end");
        updateEditor();
        syncControls();
        editor.focus();
    });

    form.addEventListener("submit", event => {
        event.preventDefault();
        if (!active || save.disabled) return;
        const { cell } = active;
        const payload = { ...cellData(), ...rangeData() };
        if (editor.value !== active.originalNote) payload.content = editor.value;
        if (active.selectedStatus !== active.originalStatus) payload.status = active.selectedStatus;
        mutate(async () => {
            const entry = await request(dialog.dataset.cellUrl, "POST", payload);
            paintCell(cell, entry, entry.predictionDate, entry.stats);
        }, "Could not save the entry. Your changes are still here.");
    });

    remove.addEventListener("click", () => {
        if (!active?.entryId || !window.confirm("Delete this entry and its note?")) return;
        const { cell } = active;
        const { entryId, topicId, localDate } = cellData();
        const params = new URLSearchParams({ topicId, localDate, ...rangeData() });
        if (container.dataset.trackerUpcomingFrom) params.set("upcomingFrom", container.dataset.trackerUpcomingFrom);
        mutate(async () => {
            const result = await request(dialog.dataset.cellUrl + "/" + entryId + "?" + params, "DELETE");
            paintCell(cell, null, result.predictionDate, result.stats);
            cell.dispatchEvent(new CustomEvent("tracker-scope-changed", { bubbles: true, detail: result }));
        }, "Could not delete the entry.");
    });

    container.addEventListener("tracker-move-request", async event => {
        const { source, target, announce } = event.detail;
        if (active || moving) {
            announce("Finish the current entry change first.");
            return;
        }
        moving = true;
        try {
            const result = await request(dialog.dataset.cellUrl + "/move", "POST", {
                entryId: source.dataset.entryId,
                sourceTopicId: source.dataset.topicId,
                sourceDate: source.dataset.dateLocal,
                targetTopicId: target.dataset.topicId,
                targetDate: target.dataset.dateLocal,
                upcomingFrom: container.dataset.trackerUpcomingFrom,
                ...rangeData()
            });
            paintCell(source, null, result.source.predictionDate, result.source.stats, false);
            paintCell(target, result.target, result.target.predictionDate, result.target.stats, false);
            if (source.closest("tr") !== target.closest("tr")) notifyRow(source, result.source.stats);
            notifyRow(target, result.target.stats);
            announce("Entry moved.");
            source.dispatchEvent(new CustomEvent("tracker-scope-changed", { bubbles: true, detail: result.source }));
        } catch (error) {
            announce(error.status === 409 ? "The target is occupied or the source changed. Refresh the tracker and try again."
                : "Could not confirm the move. Refresh the tracker before retrying.");
        } finally {
            moving = false;
        }
    });

    statusButtons.forEach(button => button.addEventListener("click", () => {
        active.selectedStatus = Number(button.dataset.status);
        syncControls();
    }));

    edit.addEventListener("click", () => {
        const cell = active?.cell;
        if (!cell) return;

        const link = cell.querySelector("[data-href]");
        if (link) {
            window.location.href = link.dataset.href;
        } else if (cell.classList.contains("day-tracker-topic")) {
            const { entryId, topicId, categoryId, dateLocal } = cell.dataset;
            const params = { categoryId, returnPage: "dayTracker" };
            window.location.href = entryId
                ? entryUrl(dialog.dataset.entryEditUrl + "/" + entryId, params)
                : entryUrl(dialog.dataset.entryNewUrl, { ...params, topicId, dateYmd: dateLocal });
        }
    });
    preview.addEventListener("click", () => {
        if (!active?.entryId) return;
        const noteUrl = dialog.dataset.entryUrl + "/" + active.entryId + "/note-full?details=true";
        dialog.addEventListener("hidden.bs.modal", () => {
            htmx.ajax("GET", noteUrl, { target: "#noteModal .modal-body", swap: "innerHTML" });
        }, { once: true });
        closeDialog();
    });

    const noteModal = document.getElementById("noteModal");
    const noteBody = noteModal.querySelector(".modal-body");
    document.body.addEventListener("htmx:afterSwap", event => {
        if (event.detail.target === noteBody) bootstrap.Modal.getOrCreateInstance(noteModal).show();
    });
    document.getElementById("copyNoteBtn").addEventListener("click", () => {
        navigator.clipboard.writeText((noteBody.querySelector(".entry-note-markdown") ?? noteBody).innerText);
    });
})();
