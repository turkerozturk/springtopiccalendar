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
    const splitButton = dialog.querySelector("[data-cell-split]");
    const idleButton = dialog.querySelector("[data-cell-add-idle]");
    const editor = document.getElementById("tracker-cell-note");
    const contextRoot = form.querySelector("[data-context-picker]");
    const context = contextRoot.contextPicker;
    const save = document.getElementById("tracker-cell-note-save");
    const newline = document.getElementById("tracker-cell-note-newline");
    const remove = document.getElementById("tracker-cell-delete");
    const message = document.getElementById("tracker-cell-message");
    const edit = dialog.querySelector(".edit-btn");
    const historyLink = document.getElementById("tracker-cell-history");
    const attachmentLink = document.getElementById("tracker-cell-attachments");
    const attachmentCount = attachmentLink.querySelector("[data-cell-attachment-count]");
    const preview = dialog.querySelector(".note-read-btn");
    const files = dialog.querySelector("dtt-entry-files");
    const details = document.getElementById("tracker-entry-details");
    const noteBody = details.querySelector("[data-details-body]");
    const copy = document.getElementById("copyNoteBtn");
    let detailRequest;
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
        const locked = active.pending || active.closing || active.timerSaving || active.draft?.blocked === true;
        editor.disabled = !active.noteReady || locked;
        newline.disabled = editor.disabled;
        const noteChanged = active.entryId ? editor.value !== active.originalNote : Boolean(editor.value.trim());
        contextRoot.disabled = editor.disabled;
        save.disabled = editor.disabled || files.pending ||
            (!noteChanged && active.selectedStatus === active.originalStatus && !context.snapshot());
        remove.hidden = !active.entryId;
        splitButton.hidden = !active.entryId || locked || !active.noteReady;
        splitButton.dataset.splitEntry = active.entryId || "";
        idleButton.hidden = !active.entryId;
        idleButton.disabled = locked || !active.noteReady || !window.dttIdle?.capture();
        historyLink.hidden = !active.entryId || locked;
        attachmentLink.hidden = !active.noteReady || locked;
        attachmentLink.querySelector("[data-file-label]").textContent = active.entryId ? "Attachments" : "Save & attach";
        dialog.querySelector("[data-pending-files]").hidden = !files.pending;
        if (!historyLink.hidden) {
            historyLink.href = dialog.dataset.entryUrl + "/" + active.entryId + "/audit";
            attachmentLink.disabled = !active.noteReady;
        }
        remove.disabled = locked || files.pending;
        preview.disabled = !active.entryId || locked;
        edit.disabled = locked || files.pending || (active.marker && !active.noteReady);
        statusButtons.forEach(button => {
            button.disabled = locked || !active.noteReady;
            button.setAttribute("aria-pressed", String(Number(button.dataset.status) === active.selectedStatus));
        });
    }

    function bindCellDraft(opened) {
        const drafts = window.dttEntryDrafts;
        if (!drafts) return;
        const key = drafts.keyFor(opened.entryId, opened.topicId, opened.localDate);
        opened.draft = drafts.bind(key, dialog.querySelector("[data-entry-draft]"),
            () => ({ note: editor.value, status: opened.selectedStatus, context: context.snapshot() }),
            values => {
                if ("context" in values) context.restore(values.context);
                if ("note" in values) fillEditor(values.note);
                if ("status" in values) opened.selectedStatus = values.status;
            }, () => { if (active === opened) syncControls(); });
        void opened.draft.start();
        syncControls();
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
        if (!active?.relations?.length || active.pending || active.timerSaving || files.pending) return;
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

    async function mutate(action, errorText, { deleting = false, attach = false } = {}) {
        active.pending = true;
        syncControls();
        showMessage("");
        try {
            const result = await action();
            if (result === false) return;
            const nextKey = result?.id && !active.entryId ? window.dttEntryDrafts?.keyFor(result.id) : null;
            active.draft?.finish(deleting, nextKey);
            if (attach) {
                active.entryId = result.id;
                active.originalStatus = active.selectedStatus = result.status;
                active.originalNote = editor.value;
                context.reset(result.contextLinks);
                active.notifyOnClose = result;
                bindCellDraft(active);
                setupTimers(active, result);
                showMessage("Entry saved. Choose files to attach.");
                openFiles();
                return;
            }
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

    function setupTimers(opened, entry) {
        window.dttStopwatches?.setEntry({ entryId: entry.id, topicId: opened.topicId });
        window.dttCountdown?.setEntry({ id: entry.id, topicId: opened.topicId,
            localDate: opened.localDate, title: title.textContent,
            countdownSeconds: entry.countdownSeconds, alarmSound: entry.countdownAlarmSound });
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
        editor.dispatchEvent(new Event("gps-reset"));
        active = opened;
        context.reset();
        dialog.dispatchEvent(new CustomEvent("tracker-topic-open", { detail: { topicId, title:
            trigger.querySelector("[data-topic-name]")?.textContent || row?.dataset.trackerTopic || "Topic" } }));
        dialog.querySelector("[data-entry-draft]").hidden = true;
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

        if (opened.noteReady) {
            bindCellDraft(opened);
            return;
        }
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
            context.reset(entry.contextLinks);
            opened.noteReady = true;
            opened.originalStatus = opened.selectedStatus = entry.status ?? 0;
            fillEditor(entry.content);
            opened.relations = relationsOf(entry);
            showRelations(relationList, opened.relations);
            relationSection.hidden = !opened.relations.length;
            showDuration(entry.durationSeconds, entry.durationCount);
            attachmentCount.textContent = entry.attachmentCount > 0 ? " (" + entry.attachmentCount + ")" : "";
            opened.originalNote = editor.value;
            bindCellDraft(opened);
            setupTimers(opened, entry);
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
        if (active?.pending || active?.timerSaving || files.busy ||
                (files.pending && !window.confirm("Discard the selected files that have not been uploaded?"))) {
            event.preventDefault();
        } else if (active) {
            active.closing = true;
        }
    });
    dialog.addEventListener("hidden.bs.modal", () => {
        const opened = active;
        opened?.draft?.detach();
        active = null;
        context.reset();
        hideDetails();
        files.reset();
        window.dttCountdown?.setEntry(null);
        window.dttStopwatches?.setEntry(null);
        if (opened?.notifyOnClose) {
            opened.trigger.dispatchEvent(new CustomEvent("tracker-scope-changed", { bubbles: true, detail: opened.notifyOnClose }));
        }
        if (opened?.trigger.classList.contains("day-tracker-topic")) opened.trigger.focus({ preventScroll: true });
        if (opened?.relations === highlighted) relationPanel?.querySelector("[data-relation-clear]").focus({ preventScroll: true });
        if (opened?.marker) opened.trigger.querySelector(".tracker-day-entry")?.focus({ preventScroll: true });
    });

    async function fillNewCell(part, date) {
        const cell = container.querySelector('[data-topic-id="' + part.topicId
            + '"][data-date-local="' + date + '"]:not([data-entry-id])');
        if (!cell) return;
        try {
            const entry = await request(dialog.dataset.cellUrl + "/" + part.entryId);
            const statuses = container.dataset.trackerStatuses;
            if (statuses && !statuses.split(",").includes(String(entry.status))) return;
            if (cell.isConnected && !cell.dataset.entryId) paintCell(cell, entry, entry.predictionDate, entry.stats);
        } catch {
            if (active) showMessage("Saved. Refresh the tracker to update the other cells.");
        }
    }
    document.addEventListener("idle-time-saved", ({ detail }) => void fillNewCell(detail, detail.date));
    document.addEventListener("entry-split-saved", async ({ detail }) => {
        if (String(active?.entryId) === String(detail.entryId)) {
            showDuration(detail.durationSeconds, detail.durationCount);
            active.relations = relationsOf({ ...detail, id: detail.entryId });
            showRelations(relationList, active.relations);
            relationSection.hidden = !active.relations.length;
            showMessage("Details saved. Your note and status are unchanged.");
        }
        // Fill newly created cells without reloading the page or losing the open note draft.
        for (const part of detail.details) {
            if (part.created) await fillNewCell(part, detail.date);
        }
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
    contextRoot.addEventListener("change", () => {
        if (!active) return;
        active.draft?.capture();
        syncControls();
        modal.handleUpdate();
    });
    editor.addEventListener("input", () => {
        updateEditor();
        active?.draft?.capture();
        syncControls();
    });
    newline.addEventListener("click", () => {
        editor.setRangeText("\n", editor.selectionStart, editor.selectionEnd, "end");
        updateEditor();
        active?.draft?.capture();
        syncControls();
        editor.focus();
    });

    document.addEventListener("dtt-idle-availability", () => {
        if (active) syncControls();
    });

    idleButton.addEventListener("click", async () => {
        if (!active || idleButton.disabled) return;
        const opened = active;
        idleButton.disabled = true;
        const fresh = await window.dttIdle.refresh();
        if (active !== opened) return;
        syncControls();
        if (!fresh) { showMessage("Could not refresh idle time. Try again.", true); return; }
        const idle = window.dttIdle.capture();
        if (!idle) {
            syncControls();
            showMessage("No idle time is available.");
            return;
        }
        if (idleButton.disabled) return;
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
        if (active && !save.disabled) saveCell(false);
    });

    function saveCell(attach) {
        const opened = active;
        const payload = { ...cellData(), ...rangeData(), upcomingFrom: container.dataset.trackerUpcomingFrom };
        if (editor.value !== active.originalNote) payload.content = editor.value;
        if (context.snapshot()) payload.context = context.payload();
        if (attach || active.selectedStatus !== active.originalStatus) payload.status = active.selectedStatus ?? 0;
        mutate(async () => {
            const entry = await request(dialog.dataset.cellUrl, "POST", payload);
            paintEdited(opened, entry, entry);
            showDuration(entry.durationSeconds, entry.durationCount);
            // Some views refresh when an entry leaves their scope. Let the upload finish first.
            if (!attach) opened.notifyOnClose = entry;
            return entry;
        }, "Could not save the entry. Your changes are still here.", { attach });
    }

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
                if (!window.confirm("Remove this entry and its follow-up links? The other entries will remain.")) return false;
                params.set("confirmFollowups", "true");
                result = await send();
            }
            paintEdited(opened, null, result);
            opened.notifyOnClose = result;
        }, "Could not delete the entry.", { deleting: true });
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
        active.draft?.capture();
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
    contextRoot.addEventListener("context-layout", layout);
    function layout() {
        const wide = !details.hidden || !files.hidden;
        const box = dialog.querySelector(".modal-dialog");
        box.classList.toggle("modal-lg", wide);
        box.classList.toggle("modal-sm", !wide && contextRoot.querySelector("#context-options").hidden);
        for (const [button, region] of [[attachmentLink, files], [preview, details]]) {
            button.setAttribute("aria-expanded", String(!region.hidden));
            button.classList.toggle("active", !region.hidden);
        }
        if (active) modal.handleUpdate();
    }

    function hideDetails() {
        detailRequest?.abort();
        details.hidden = true;
        noteBody.replaceChildren();
        layout();
    }

    function openFiles() {
        if (!active?.entryId) return;
        hideDetails();
        files.open(active.entryId);
        files.scrollIntoView({ block: "nearest" });
    }

    files.addEventListener("entry-files-count", event => {
        attachmentCount.textContent = event.detail ? " (" + event.detail + ")" : "";
    });
    files.addEventListener("entry-files-change", () => {
        layout();
        if (active) syncControls();
    });
    attachmentLink.addEventListener("click", () => {
        if (!active?.noteReady || active.pending) return;
        if (!active.entryId) saveCell(true);
        else if (files.hidden) openFiles();
        else files.collapse();
    });
    details.querySelector("[data-hide-details]").addEventListener("click", hideDetails);
    noteBody.addEventListener("click", event => {
        if (event.target.closest("[data-open-entry-files]")) {
            event.preventDefault();
            openFiles();
        }
    });
    preview.addEventListener("click", async () => {
        if (!active?.entryId) return;
        if (!details.hidden) {
            hideDetails();
            return;
        }
        files.collapse();
        const opened = active;
        detailRequest = new AbortController();
        const signal = detailRequest.signal;
        details.hidden = false;
        copy.disabled = true;
        copy.textContent = "Copy note";
        noteBody.textContent = "Loading…";
        layout();
        try {
            const url = dialog.dataset.entryUrl + "/" + opened.entryId + "/note-full?details=true";
            const response = await fetch(url, { signal, cache: "no-store", redirect: "error" });
            if (!response.ok) throw new Error();
            const html = await response.text();
            if (signal.aborted || active !== opened) return;
            noteBody.innerHTML = html;
            noteBody.querySelector("[data-note-file-links]")?.remove();
            copy.disabled = !noteBody.querySelector(".entry-note-markdown")?.textContent.trim();
            details.scrollIntoView({ block: "nearest" });
        } catch {
            if (!signal.aborted) noteBody.textContent = "Could not load the saved note. Collapse and reopen to retry.";
        }
    });
    copy.addEventListener("click", async () => {
        const note = noteBody.querySelector(".entry-note-markdown");
        if (!note) return;
        try {
            await navigator.clipboard.writeText(note.innerText);
            copy.textContent = "Copied";
        } catch {
            copy.textContent = "Copy failed";
        }
    });
})();
