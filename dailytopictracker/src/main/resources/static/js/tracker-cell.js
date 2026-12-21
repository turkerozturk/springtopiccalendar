(() => {
    const container = document.querySelector("[data-tracker-entry-container]");
    if (!container) return;

    const dialog = document.getElementById("statusModal");
    const modal = bootstrap.Modal.getOrCreateInstance(dialog);
    const title = document.getElementById("statusModalTitle");
    const markerDate = document.getElementById("tracker-cell-marker-date");
    const form = document.getElementById("tracker-cell-note-form");
    const duration = document.getElementById("tracker-entry-duration");
    const savedDuration = duration.querySelector("[data-saved-duration]");
    const additions = duration.querySelector("[data-time-additions]");
    const idleButton = dialog.querySelector("[data-cell-add-idle]");
    const editor = document.getElementById("tracker-cell-note");
    const save = document.getElementById("tracker-cell-note-save");
    const newline = document.getElementById("tracker-cell-note-newline");
    const remove = document.getElementById("tracker-cell-delete");
    const message = document.getElementById("tracker-cell-message");
    const edit = dialog.querySelector(".edit-btn");
    const historyLink = document.getElementById("tracker-cell-history");
    const attachmentLink = document.getElementById("tracker-cell-attachments");
    const attachmentCount = attachmentLink.querySelector("[data-cell-attachment-count]");
    const preview = dialog.querySelector(".note-read-btn");
    const statusButtons = dialog.querySelectorAll(".status-btn");
    const csrfName = document.querySelector('meta[name="_csrf_header"]').content;
    const csrfToken = document.querySelector('meta[name="_csrf"]').content;
    const relationSection = dialog.querySelector("[data-cell-relations]");
    const relationList = relationSection.querySelector("[data-cell-relation-list]");
    const highlightButton = relationSection.querySelector("[data-highlight-relations]");
    const relationPanel = document.getElementById("tracker-relation-panel");
    const relationClasses = ["tracker-entry-linked", "tracker-entry-followup"];
    let highlighted = [];
    let active;
    let moving = false;

    document.querySelectorAll("[data-tracker-show]").forEach(control => {
        const setting = control.dataset.trackerShow;
        const key = "dtt.tracker.show." + setting;
        function load() {
            try { control.checked = localStorage.getItem(key) !== "off"; } catch {}
            container.setAttribute("data-show-" + setting, String(control.checked));
        }
        control.addEventListener("change", () => {
            container.setAttribute("data-show-" + setting, String(control.checked));
            try { localStorage.setItem(key, control.checked ? "on" : "off"); } catch {}
        });
        window.addEventListener("storage", event => { if (event.key === key) load(); });
        load();
    });

    const animationPreference = document.querySelector("[data-tracker-animate]");
    if (animationPreference) {
        const key = "dtt.tracker.animate";
        const reducedMotion = matchMedia("(prefers-reduced-motion: reduce)");
        let preference;
        try {
            preference = localStorage.getItem(key);
        } catch {
            // Follow the device default if storage is unavailable.
        }
        container.dataset.trackerMotion = preference === "on" || preference === "off" ? preference : "auto";
        animationPreference.checked = preference === "on" || (preference !== "off" && !reducedMotion.matches);
        reducedMotion.addEventListener("change", event => {
            if (container.dataset.trackerMotion === "auto") animationPreference.checked = !event.matches;
        });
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

    function showDuration(seconds, count) {
        duration.hidden = seconds == null && count == null;
        savedDuration.textContent = "Saved duration: " + (seconds == null ? "—" : window.dttDuration?.(seconds) ?? seconds);
        additions.hidden = count == null;
        additions.textContent = count == null ? "" : "Time additions: " + count;
    }

    function showMessage(text, isError = false) {
        message.textContent = text;
        message.classList.toggle("text-danger", isError);
        message.hidden = !text;
    }

    function syncControls() {
        const locked = active.pending || active.closing || active.timerSaving;
        editor.disabled = !active.noteReady || locked;
        newline.disabled = editor.disabled;
        const noteChanged = active.entryId ? editor.value !== active.originalNote : Boolean(editor.value.trim());
        save.disabled = editor.disabled || (!noteChanged && active.selectedStatus === active.originalStatus);
        remove.hidden = !active.entryId;
        idleButton.hidden = !active.entryId;
        idleButton.disabled = locked || !active.noteReady || !window.dttIdle?.capture();
        historyLink.hidden = !active.entryId || locked;
        attachmentLink.hidden = historyLink.hidden;
        if (!historyLink.hidden) {
            historyLink.href = dialog.dataset.entryUrl + "/" + active.entryId + "/audit";
            attachmentLink.href = dialog.dataset.attachmentsUrl + "/" + active.entryId;
        }
        remove.disabled = locked;
        preview.disabled = !active.entryId || locked;
        edit.disabled = locked || (active.marker && !active.noteReady);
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
        if (method !== "GET" && window.dttSession) {
            return window.dttSession.write(url, {
                method, headers: { "Content-Type": "application/json" },
                body: data === undefined ? undefined : JSON.stringify(data)
            }).then(response => {
                if (!response.ok) throw Object.assign(new Error("Entry update failed"), { status: response.status });
                return response.json();
            }).catch(error => {
                if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error);
                throw error;
            });
        }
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

    function relationsOf(entry) {
        const related = new Map();
        for (const event of entry.relations || []) {
            const followup = event.source === "follow_up";
            const label = !followup ? relationSection.dataset.linked : String(event.followupSource) === String(entry.id)
                ? relationSection.dataset.followup : relationSection.dataset.source;
            for (const member of event.members) {
                const kind = followup ? "followup" : "linked";
                related.set(kind + ":" + member.entryId, { ...member, kind, label });
            }
        }
        return [...related.values()];
    }

    function showRelations(list, relations) {
        list.replaceChildren(...relations.map(relation => {
            const item = document.createElement("li");
            const link = document.createElement("a");
            link.href = dialog.dataset.entryEditUrl + "/" + relation.entryId;
            link.target = "_blank";
            link.rel = "noopener";
            const [yyyy, MM, dd] = (relation.date || "").split("-");
            const parts = { yyyy, MM, dd };
            const date = relation.date
                ? dialog.dataset.relationDatePattern.replace(/yyyy|MM|dd/g, part => parts[part]) : "";
            link.textContent = [date, relation.name].filter(Boolean).join(" · ");
            item.append(link, " (" + relation.label + ")");
            return item;
        }));
    }

    function paintRelations() {
        if (!relationPanel) return;
        const cells = container.querySelectorAll("td.pivot-table-entry-cell[data-entry-id]");
        const byId = new Map();
        for (const cell of container.querySelectorAll(".tracker-entry-linked, .tracker-entry-followup")) {
            cell.classList.remove(...relationClasses);
        }
        for (const cell of cells) byId.set(cell.dataset.entryId, cell);
        const offscreen = highlighted.filter(relation => {
            const cell = byId.get(String(relation.entryId));
            if (!cell || !cell.getClientRects().length || getComputedStyle(cell).visibility !== "visible") return true;
            cell.classList.add("tracker-entry-" + relation.kind);
            return false;
        });
        showRelations(relationPanel.querySelector("[data-offscreen-relations]"), offscreen);
        relationPanel.querySelector("[data-offscreen-relation-group]").hidden = !offscreen.length;
        relationPanel.hidden = !highlighted.length;
    }

    highlightButton?.addEventListener("click", () => {
        if (!active?.relations?.length || active.pending || active.timerSaving) return;
        highlighted = active.relations;
        paintRelations();
        closeDialog();
    });
    relationPanel?.querySelector("[data-relation-clear]").addEventListener("click", () => {
        highlighted = [];
        paintRelations();
    });
    container.addEventListener("tracker-status-updated", () => {
        if (highlighted.length) requestAnimationFrame(paintRelations);
    });
    document.addEventListener("input", () => {
        if (highlighted.length) requestAnimationFrame(paintRelations);
    });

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
        paintRowPrediction(cell.closest("tr"), predictionDate);
        if (notify) notifyRow(cell, stats);
    }

    function paintRowPrediction(row, predictionDate) {
        row.querySelectorAll(".pivot-table-entry-cell").forEach(cell => paintPrediction(cell, predictionDate));
    }

    function paintEdited(opened, entry, result) {
        let cell = opened.cell;
        if (opened.marker && entry) {
            const statuses = container.dataset.trackerStatuses;
            if (statuses && !statuses.split(",").includes(String(entry.status))) {
                entry = null;
            } else if (!cell) {
                cell = [...opened.row.querySelectorAll(".pivot-table-entry-cell:not([data-entry-id])")]
                    .find(dayCell => dayCell.dataset.dateLocal === opened.localDate);
            }
        }
        if (cell) {
            paintCell(cell, entry, result.predictionDate, result.stats);
        } else {
            paintRowPrediction(opened.row, result.predictionDate);
            notifyRow(opened.row, result.stats);
        }
    }

    function notifyRow(cell, stats) {
        cell.dispatchEvent(new CustomEvent("tracker-status-updated", { bubbles: true, detail: stats }));
    }

    function rangeData() {
        const { trackerRangeStart, trackerRangeEnd } = container.dataset;
        return trackerRangeStart ? { rangeStart: trackerRangeStart, rangeEnd: trackerRangeEnd } : {};
    }

    function cellData() {
        const { entryId, topicId, localDate } = active;
        return { entryId, topicId, localDate };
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
        const trigger = event.target.closest(".pivot-table-entry-cell, .day-tracker-topic, [data-tracker-marker-date]");
        if (!trigger || active || moving) return;

        const row = trigger.closest("tr");
        const marker = trigger.dataset.trackerMarkerDate;
        const { entryId = null, oldStatus, topicId = row?.dataset.trackerTopicId,
            categoryId = row?.dataset.trackerCategoryId, dateLocal = marker } = trigger.dataset;
        const status = entryId ? Number(oldStatus ?? 0) : null;
        const opened = { trigger, row, marker, cell: marker ? null : trigger, entryId, topicId,
            categoryId, localDate: dateLocal, noteReady: !entryId && !marker, originalNote: "",
            originalStatus: status, selectedStatus: status, pending: false, shown: false, closing: false, focusAtEnd: false };
        active = opened;
        relationSection.hidden = true;
        relationList.replaceChildren();
        title.textContent = trigger.querySelector("[data-topic-name]")?.textContent || row?.dataset.trackerTopic || "Entry";
        title.title = title.textContent;
        markerDate.hidden = !marker;
        markerDate.textContent = marker ?? "";
        markerDate.dateTime = marker ?? "";
        dialog.querySelectorAll("[data-day-link]").forEach(link => {
            link.href = trigger.dataset[link.dataset.dayLink];
        });
        fillEditor("");
        showDuration(null);
        attachmentCount.textContent = "";
        showMessage(opened.noteReady ? "" : "Loading note…");
        syncControls();
        modal.show();

        if (opened.noteReady) return;
        try {
            const url = marker ? entryUrl(dialog.dataset.cellUrl + "/marker",
                { topicId, localDate: marker, metric: trigger.dataset.trackerMetric }) : dialog.dataset.cellUrl + "/" + entryId;
            const entry = await request(url);
            if (active !== opened || opened.closing) return;
            if (marker) {
                opened.entryId = entry.id;
                opened.cell = [...row.querySelectorAll(".pivot-table-entry-cell[data-entry-id]")]
                    .find(cell => cell.dataset.entryId === String(entry.id));
            }
            opened.noteReady = true;
            opened.originalStatus = opened.selectedStatus = entry.status ?? 0;
            fillEditor(entry.content);
            opened.relations = relationsOf(entry);
            showRelations(relationList, opened.relations);
            relationSection.hidden = !opened.relations.length;
            showDuration(entry.durationSeconds, entry.durationCount);
            attachmentCount.textContent = entry.attachmentCount > 0 ? " (" + entry.attachmentCount + ")" : "";
            opened.originalNote = editor.value;
            window.dttStopwatches?.setEntry({ entryId: entry.id, topicId });
            window.dttCountdown?.setEntry({ id: entry.id, topicId, localDate: dateLocal, title: title.textContent,
                countdownSeconds: entry.countdownSeconds, alarmSound: entry.countdownAlarmSound });
            opened.focusAtEnd = Boolean(editor.value);
            showMessage("");
        } catch {
            if (active !== opened || opened.closing) return;
            showMessage(marker ? "Could not load this entry. Refresh the tracker and try again."
                : "Could not load the note. Reopen the cell to try again.", true);
        }
        syncControls();
    });

    dialog.addEventListener("shown.bs.modal", () => {
        active.shown = true;
        if (active.closing) modal.hide();
    });
    dialog.addEventListener("hide.bs.modal", event => {
        if (active?.pending || active?.timerSaving) {
            event.preventDefault();
        } else if (active) {
            active.closing = true;
        }
    });
    dialog.addEventListener("hidden.bs.modal", () => {
        const opened = active;
        active = null;
        window.dttCountdown?.setEntry(null);
        window.dttStopwatches?.setEntry(null);
        if (opened?.trigger.classList.contains("day-tracker-topic")) opened.trigger.focus({ preventScroll: true });
        if (opened?.relations === highlighted) relationPanel?.querySelector("[data-relation-clear]").focus({ preventScroll: true });
        if (opened?.marker) opened.trigger.querySelector(".tracker-day-entry")?.focus({ preventScroll: true });
    });

    document.addEventListener("stopwatch-feedback", event => {
        if (active) showMessage(event.detail);
    });
    document.addEventListener("stopwatch-saved", event => {
        if (String(active?.entryId) === String(event.detail.entryId)) showDuration(event.detail.durationSeconds, event.detail.durationCount);
    });
    message.addEventListener("timer-conflict", event => showMessage(event.detail, true));

    document.addEventListener("countdown-before-save", event => {
        if (String(active?.entryId) !== String(event.detail.id)) return;
        if (active.pending || !active.noteReady) {
            event.preventDefault();
        } else {
            active.timerSaving = true;
            syncControls();
        }
    });

    document.addEventListener("countdown-saved", ({ detail: { entryId, durationSeconds, durationCount } }) => {
        if (String(active?.entryId) === String(entryId)) {
            showDuration(durationSeconds, durationCount);
            showMessage("Time added to this entry.");
        }
    });

    document.addEventListener("countdown-save-finished", () => {
        if (!active?.timerSaving) return;
        active.timerSaving = false;
        syncControls();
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

    document.addEventListener("dtt-idle-availability", () => {
        if (active) syncControls();
    });

    idleButton.addEventListener("click", async () => {
        if (!active || idleButton.disabled) return;
        const idle = window.dttIdle.capture();
        if (!idle) {
            syncControls();
            showMessage("No idle time is available.");
            return;
        }
        const { entryId, topicId, localDate } = cellData();
        const amount = window.dttDuration((idle.through - idle.since) / 1000);
        const target = idle.acrossDays ? " across the days it covers for this topic?" : " to this entry?";
        if (!window.confirm("Add " + amount + " of idle time" + target)) return;

        active.pending = true;
        syncControls();
        showMessage("");
        try {
            const result = await request(dialog.dataset.cellUrl + "/" + entryId + "/idle", "POST",
                { topicId, localDate, idle: { since: idle.since, through: idle.through } });
            showDuration(result.durationSeconds, result.durationCount);
            showMessage(idle.acrossDays ? "Idle time added across its dates. Refresh to see all entries." : "Idle time added to this entry.");
        } catch (error) {
            showMessage(error.status === 422 ? "Idle time changed. Try again with the current time."
                : error.status === 404 || error.status === 409 ? "The entry changed or its totals could not be updated."
                : "Could not confirm the idle time update.", true);
        } finally {
            await window.dttIdle.refresh();
            active.pending = false;
            syncControls();
        }
    });

    form.addEventListener("submit", event => {
        event.preventDefault();
        if (!active || save.disabled) return;
        const opened = active;
        const payload = { ...cellData(), ...rangeData(), upcomingFrom: container.dataset.trackerUpcomingFrom };
        if (editor.value !== active.originalNote) payload.content = editor.value;
        if (active.selectedStatus !== active.originalStatus) payload.status = active.selectedStatus;
        mutate(async () => {
            const entry = await request(dialog.dataset.cellUrl, "POST", payload);
            paintEdited(opened, entry, entry);
            showDuration(entry.durationSeconds, entry.durationCount);
            opened.trigger.dispatchEvent(new CustomEvent("tracker-scope-changed", { bubbles: true, detail: entry }));
        }, "Could not save the entry. Your changes are still here.");
    });

    remove.addEventListener("click", () => {
        if (!active?.entryId || !window.confirm("Delete this entry and its note?")) return;
        const opened = active;
        const { entryId, topicId, localDate } = cellData();
        const params = new URLSearchParams({ topicId, localDate, ...rangeData() });
        if (container.dataset.trackerUpcomingFrom) params.set("upcomingFrom", container.dataset.trackerUpcomingFrom);
        mutate(async () => {
            const send = () => request(dialog.dataset.cellUrl + "/" + entryId + "?" + params, "DELETE");
            let result;
            try {
                result = await send();
            } catch (error) {
                if (error.status !== 412) throw error;
                if (!window.confirm("Remove this entry and its follow-up links? The other entries will remain.")) return;
                params.set("confirmFollowups", "true");
                result = await send();
            }
            paintEdited(opened, null, result);
            opened.trigger.dispatchEvent(new CustomEvent("tracker-scope-changed", { bubbles: true, detail: result }));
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
            const payload = {
                entryId: source.dataset.entryId,
                sourceTopicId: source.dataset.topicId,
                sourceDate: source.dataset.dateLocal,
                targetTopicId: target.dataset.topicId,
                targetDate: target.dataset.dateLocal,
                upcomingFrom: container.dataset.trackerUpcomingFrom,
                ...rangeData()
            };
            const send = () => request(dialog.dataset.cellUrl + "/move", "POST", payload);
            let result;
            try {
                result = await send();
            } catch (error) {
                if (error.status !== 428) throw error;
                const choice = document.getElementById("tracker-move-time");
                if (!choice) throw error;
                choice.returnValue = "cancel";
                choice.showModal();
                const policy = await new Promise(resolve =>
                    choice.addEventListener("close", () => resolve(choice.returnValue), { once: true }));
                if (policy === "cancel") return;
                payload.timePolicy = policy;
                result = await send();
            }
            paintCell(source, null, result.source.predictionDate, result.source.stats, false);
            paintCell(target, result.target, result.target.predictionDate, result.target.stats, false);
            if (source.closest("tr") !== target.closest("tr")) notifyRow(source, result.source.stats);
            notifyRow(target, result.target.stats);
            announce(result.hasFollowups ? "Entry moved. Related entries kept their dates." : "Entry moved.");
            source.dispatchEvent(new CustomEvent("tracker-scope-changed", { bubbles: true, detail: result.source }));
        } catch (error) {
            const message = error.status === 422
                ? "The move would put a follow-up before its source. Move the related entry first or remove the link."
                : error.status === 423 ? "Stop the entry’s timer before moving it."
                : error.status === 409 ? "The target is occupied or the source changed. Refresh the tracker and try again."
                : "Could not confirm the move. Refresh the tracker before retrying.";
            announce(message, true);
        } finally {
            moving = false;
        }
    });

    statusButtons.forEach(button => button.addEventListener("click", () => {
        active.selectedStatus = Number(button.dataset.status);
        syncControls();
    }));

    edit.addEventListener("click", () => {
        if (!active) return;
        if (active.marker && active.entryId) {
            window.location.href = entryUrl(dialog.dataset.entryEditUrl + "/" + active.entryId,
                { categoryId: active.categoryId, ...pivotReturnParams() });
            return;
        }
        const cell = active.cell;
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
