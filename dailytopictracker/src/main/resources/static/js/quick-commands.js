(() => {
    const page = document.getElementById("quick-commands");
    const form = document.getElementById("command-form");
    const input = document.getElementById("command-input");
    const preview = document.getElementById("command-preview");
    const archive = document.getElementById("command-archive");
    const save = document.getElementById("command-save");
    const message = document.getElementById("command-message");
    const previewTitle = document.getElementById("command-preview-title");
    const csrfHeader = document.querySelector('meta[name="_csrf_header"]').content;
    const csrf = document.querySelector('meta[name="_csrf"]').content;
    const statuses = ["Not marked", "Done", "Warning"];
    let timer;
    let pendingPreview;
    let readyText = null;
    let previewDate;
    let saving = false;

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
            const list = el("ul", undefined, "list-unstyled mb-0");
            for (const target of line.targets) {
                const item = el("li", undefined, "py-1");
                const action = target.topicId ? (target.appends ? "Append entry" : "New entry")
                    : (target.appends ? "Append entry in this batch" : "New topic and entry");
                item.append(target.topicId ? link(target.name, page.dataset.topicUrl + target.topicId)
                    : el("strong", target.name));
                item.append(el("span", " · " + action, "small text-body-secondary"));
                if (target.entryId) item.append(" · ", link("Existing entry", page.dataset.entryUrl + target.entryId));
                if (target.note) item.append(el("div", target.note, "command-note small"));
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

    async function request(url, raw, signal, expectedToday) {
        const response = await fetch(url, {
            method: "POST",
            headers: { "Content-Type": "application/json", Accept: "application/json", [csrfHeader]: csrf },
            body: JSON.stringify({ raw, expectedToday }),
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
        save.disabled = true;
        message.textContent = "";
        const raw = input.value;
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
                const data = await request(page.dataset.previewUrl, raw, controller.signal);
                if (controller.signal.aborted || raw !== input.value) return;
                showPreview(data);
                if (!data.problems.length && data.lines.length) {
                    readyText = raw;
                    previewDate = data.archiveDate;
                    save.disabled = false;
                }
            } catch (error) {
                if (!controller.signal.aborted) message.textContent = "Could not load the preview.";
            }
        }, 250);
    }

    input.addEventListener("input", schedulePreview);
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
        save.disabled = true;
        message.textContent = "Saving…";
        try {
            const result = await request(page.dataset.saveUrl, raw, undefined, previewDate);
            input.value = "";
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
            saving = false;
        }
    });
})();
