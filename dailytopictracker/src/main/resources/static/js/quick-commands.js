(() => {
    const page = document.getElementById("quick-commands");
    const form = document.getElementById("command-form");
    const input = document.getElementById("command-input");
    const dateInput = document.getElementById("command-reference-date");
    const useToday = document.getElementById("command-use-today");
    const preview = document.getElementById("command-preview");
    const archive = document.getElementById("command-archive");
    const save = document.getElementById("command-save");
    const sentences = document.getElementById("command-sentences");
    const examples = document.getElementById("sentence-examples");
    const classicPlaceholder = input.placeholder;
    let approved;
    const message = document.getElementById("command-message");
    const previewTitle = document.getElementById("command-preview-title");
    const csrfHeader = document.querySelector('meta[name="_csrf_header"]').content;
    const csrf = document.querySelector('meta[name="_csrf"]').content;
    const statuses = ["Not marked", "Done", "Warning"];
    let timer;
    let pendingPreview;
    let readyText = null;
    let previewDate;
    let referenceDate = null;
    let today = dateInput.value;
    let saving = false;
    let readyCommand;
    const editor = window.dttCommandEditor(input, sentences, schedulePreview);

    function el(tag, text, css) {
        const node = document.createElement(tag);
        if (text !== undefined) node.textContent = text;
        if (css) node.className = css;
        return node;
    }

    function link(text, url) {
        const node = el("a", text);
        node.href = url;
        return node;
    }

    function showPreview(data) {
        previewTitle.textContent = "Preview";
        archive.textContent = `Raw archive · ${data.archiveTopic} · ${data.archiveDate}`;
        preview.replaceChildren();
        for (const problem of data.problems) {
            const prefix = problem.line ? `Line ${problem.line} · ` : "";
            preview.append(el("p", prefix + problem.message, "alert alert-danger py-2"));
        }
        for (const line of data.lines) {
            const section = el("section", undefined, "border rounded p-2 mb-2");
            section.append(el("h3", `Line ${line.number} · ${line.date} · ${statuses[line.status]}`, "h6"));
            const change = line.change;
            if (change?.seconds) {
                const total = (change.previousSeconds ?? 0) + change.seconds;
                section.append(el("div", "+" + change.seconds / 60 + " min · New total "
                    + window.dttDuration(total) + " · +1 addition", "small fw-semibold text-success"));
            }
            if (change?.nextStep) {
                if (change.previousStep) section.append(el("div", "Replaces step: " + change.previousStep, "small text-break"));
                section.append(el("div", "Next step and entry note: " + change.nextStep, "small fw-semibold text-break"));
            } else if (change && line.targets[0]?.note) {
                section.append(el("div", "Clock time in note only. No alarm.", "small text-body-secondary"));
            }
            const list = el("ul", undefined, "list-unstyled mb-0");
            for (const target of line.targets) {
                const item = el("li", undefined, "py-1");
                const action = target.value && target.appends ? editor.updateLabel : target.topicId ? (target.appends ? "Append entry" : "New entry")
                    : (target.appends ? "Append entry in this batch" : "New topic and entry");
                item.append(target.topicId ? link(target.name, page.dataset.topicUrl + target.topicId)
                    : el("strong", target.name));
                item.append(el("span", " · " + action, "small text-body-secondary"));
                if (target.entryId) item.append(" · ", link("Existing entry", page.dataset.entryUrl + target.entryId));
                if (target.value) {
                    const {before, after, grams} = target.value;
                    item.append(el("div", (before || "0") + " → " + after + (grams ? " · " + grams + " g" : ""),
                        "fw-semibold text-success text-break"));
                } else if (target.note && !change?.nextStep) item.append(el("div", target.note, "command-note small"));
                for (const measurement of target.measurements) {
                    item.append(el("span", `${measurement.amount} · ${measurement.unit}`, "badge text-bg-light me-1"));
                }
                if (target.related.length) item.append(el("div", "Related: " + target.related.join(", "), "small"));
                list.append(item);
            }
            section.append(list);
            preview.append(section);
        }
    }

    async function request(url, raw, date, signal, expectedReferenceDate) {
        const response = await fetch(url, {
            method: "POST",
            headers: { "Content-Type": "application/json", Accept: "application/json", [csrfHeader]: csrf },
            body: JSON.stringify({ raw, referenceDate: date, expectedReferenceDate, sentences: sentences.checked,
                values: editor.enabled(), approved: (sentences.checked || editor.enabled()) && expectedReferenceDate ? approved : undefined }),
            signal,
            cache: "no-store"
        });
        if (!response.ok || response.redirected) {
            const error = new Error("Command request failed");
            error.status = response.status;
            throw error;
        }
        return response.json();
    }

    function schedulePreview() {
        clearTimeout(timer);
        pendingPreview?.abort();
        readyText = null;
        approved = null;
        save.disabled = true;
        message.textContent = "";
        const raw = input.value;
        const date = referenceDate;
        const command = editor.prepare();
        if (command === null) {
            archive.textContent = "";
            preview.replaceChildren();
            return;
        }
        if (!raw.trim()) {
            archive.textContent = "";
            previewTitle.textContent = "Preview";
            preview.replaceChildren(el("p", "Type a command to see what will be saved.", "text-body-secondary mb-0"));
            return;
        }
        timer = setTimeout(async () => {
            const controller = new AbortController();
            pendingPreview = controller;
            try {
                const data = await request(page.dataset.previewUrl, command, date, controller.signal);
                if (controller.signal.aborted || raw !== input.value || date !== referenceDate) return;
                if (date === null) today = dateInput.value = data.archiveDate;
                showPreview(data);
                if (!data.problems.length && data.lines.length) {
                    approved = data;
                    readyText = raw;
                    readyCommand = command;
                    previewDate = data.archiveDate;
                    save.disabled = false;
                }
            } catch (error) {
                if (!controller.signal.aborted) message.textContent = "Could not load the preview.";
            }
        }, 250);
    }

    function changeReferenceDate(nextDate) {
        if (nextDate !== referenceDate && !saving &&
                (!input.value.trim() || window.confirm("Change the reference date for your unsaved commands? Your text will be kept and the preview recalculated."))) {
            referenceDate = nextDate;
            if (input.value.trim()) {
                archive.textContent = "";
                preview.replaceChildren(el("p", "Updating the preview…", "text-body-secondary mb-0"));
            }
            schedulePreview();
        }
        dateInput.value = referenceDate ?? today;
        useToday.disabled = saving || referenceDate === null;
    }

    dateInput.addEventListener("change", () => {
        changeReferenceDate(dateInput.validity.valid ? dateInput.value || null : referenceDate);
    });
    useToday.addEventListener("click", () => changeReferenceDate(null));

    const completion = document.getElementById("command-completion");
    const search = document.getElementById("command-topic-search");
    const searchResults = document.getElementById("command-search-results");

    function lookup(panel, onSelect) {
        const status = panel.querySelector("[role=status]");
        const results = panel.querySelector(".list-group");
        let timer;
        let request;
        return query => {
            clearTimeout(timer);
            request?.abort();
            results.replaceChildren();
            panel.hidden = !query;
            if (!query) return;
            status.textContent = "Searching…";
            timer = setTimeout(async () => {
                const controller = new AbortController();
                request = controller;
                try {
                    const params = new URLSearchParams({ q: query });
                    const response = await fetch(page.dataset.lookupUrl + "?" + params, { signal: controller.signal });
                    if (!response.ok || response.redirected) throw new Error();
                    const topics = await response.json();
                    if (controller.signal.aborted) return;
                    status.textContent = topics.length ? "Select a topic to insert." : "No matching topics.";
                    for (const topic of topics) {
                        const button = el("button", topic.name, "list-group-item list-group-item-action py-1 text-break");
                        button.type = "button";
                        button.append(el("small", topic.categoryName + " · #" + topic.id, "d-block text-body-secondary"));
                        button.addEventListener("click", () => onSelect(topic));
                        results.append(button);
                    }
                } catch {
                    if (!controller.signal.aborted) status.textContent = "Could not search topics.";
                }
            }, 180);
        };
    }

    function insertTopic(topic, start, end) {
        if (input.readOnly) return;
        const label = topic.name.replace(/[\r\n\v\f\u0085\u2028\u2029]+/g, " ").replace(/[\\}]/g, "\\$&");
        const previous = input.value.slice(0, start);
        const next = input.value.slice(end);
        const leading = /[\p{L}\p{N}_}]$/u.test(previous) ? " " : "";
        const trailing = /^[\p{L}\p{N}_*]/u.test(next) ? " " : "";
        const token = leading + "*{#" + topic.id + "|" + label + "}" + trailing;
        if (input.value.length - (end - start) + token.length > input.maxLength) {
            message.textContent = "Commands are too long to insert this topic.";
            return;
        }
        input.setRangeText(token, start, end, "end");
        input.focus();
        input.dispatchEvent(new Event("input"));
        complete("");
    }

    let match;
    const complete = lookup(completion, topic => {
        if (match && input.value === match.text) insertTopic(topic, match.start, match.end);
    });
    const find = lookup(searchResults, topic => insertTopic(topic, input.selectionStart, input.selectionEnd));

    input.addEventListener("input", () => {
        const { value: text, selectionStart: caret, selectionEnd } = input;
        const before = text.slice(0, caret);
        const word = before.match(/(?:^|[^\p{L}\p{N}*_{])(\p{Lu}[\p{L}\p{M}\p{N}_]+)$/u)?.[1];
        // The selected topic reference already has a stable ID. Leave its label alone.
        const line = before.slice(before.lastIndexOf("\n") + 1);
        const openReference = /\*\{#[0-9]+\|(?:\\.|[^\\}])*$/u.test(line);
        if (!word || caret !== selectionEnd || openReference) {
            match = null;
            complete("");
            return;
        }
        const suffix = text.slice(caret).match(/^[\p{L}\p{M}\p{N}_]*/u)[0];
        match = { text, start: caret - word.length, end: caret + suffix.length };
        complete(word);
    });
    input.addEventListener("keydown", event => {
        if (completion.hidden) return;
        if (event.key === "Escape") complete("");
        if (event.key === "ArrowDown" && completion.querySelector("button")) {
            event.preventDefault();
            completion.querySelector("button").focus();
        }
    });
    completion.addEventListener("keydown", event => {
        if (event.key === "Escape") {
            complete("");
            input.focus();
        }
    });
    search.addEventListener("input", () => find(search.value.trim()));
    input.addEventListener("input", schedulePreview);
    function switchMode() {
        examples.hidden = !sentences.checked;
        document.getElementById("command-help").hidden = sentences.checked;
        input.placeholder = sentences.checked ? examples.querySelector("button").textContent : classicPlaceholder;
        input.rows = sentences.checked ? 6 : 14;
        preview.replaceChildren();
        schedulePreview();
    }
    sentences.addEventListener("change", switchMode);
    examples.addEventListener("click", event => {
        const example = event.target.closest("button");
        if (!example || saving) return;
        input.value += (input.value && !input.value.endsWith("\n") ? "\n" : "") + example.textContent;
        input.focus();
        schedulePreview();
    });
    switchMode();
    window.addEventListener("beforeunload", event => {
        if (!input.value.trim()) return;
        event.preventDefault();
        event.returnValue = "";
    });
    form.addEventListener("submit", async event => {
        event.preventDefault();
        const raw = input.value;
        if (saving || readyText !== raw) return;
        saving = true;
        input.readOnly = true;
        sentences.disabled = true;
        editor.option.disabled = true;
        dateInput.disabled = true;
        useToday.disabled = true;
        save.disabled = true;
        message.textContent = "Saving…";
        try {
            const result = await request(page.dataset.saveUrl, readyCommand, referenceDate, undefined, previewDate);
            input.value = "";
            editor.prepare();
            complete("");
            readyText = null;
            previewTitle.textContent = "Saved";
            archive.replaceChildren("Raw archive · ", link(result.archive.name, page.dataset.entryUrl + result.archive.entryId),
                " · " + result.archive.date);
            const list = el("ul", undefined, "list-unstyled mb-0");
            for (const entry of result.entries) {
                const item = el("li", undefined, "py-1");
                item.append(link(entry.name, page.dataset.topicUrl + entry.topicId), " · ",
                    link(entry.date, page.dataset.entryUrl + entry.entryId));
                list.append(item);
            }
            preview.replaceChildren(list);
            message.textContent = "Commands saved.";
        } catch (error) {
            if (error.status === 409 || error.status === 422) {
                schedulePreview();
                message.textContent = "The preview changed. Review it and save again.";
            } else {
                message.textContent = "Could not confirm the save. The draft is still here. Check the archive before retrying.";
                save.disabled = false;
            }
        } finally {
            input.readOnly = false;
            sentences.disabled = false;
            editor.option.disabled = sentences.checked;
            dateInput.disabled = false;
            useToday.disabled = referenceDate === null;
            saving = false;
        }
    });
})();
