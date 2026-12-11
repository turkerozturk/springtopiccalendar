(() => {
    const dialog = document.getElementById("topic-action-dialog");
    if (!dialog) return;

    const body = dialog.querySelector("[data-topic-dialog-body]");
    const heading = dialog.querySelector("#topic-action-title");
    const status = dialog.querySelector("[data-topic-dialog-status]");
    const close = dialog.querySelector("[data-topic-dialog-close]");
    let request;
    let saving = false;

    function message(text, error = false) {
        status.textContent = text;
        status.classList.toggle("text-danger", error);
    }

    async function load(url) {
        request?.abort();
        const current = new AbortController();
        request = current;
        body.replaceChildren();
        message("Loading…");
        try {
            const response = await fetch(url, { cache: "no-store", signal: current.signal });
            if (!response.ok || response.redirected) throw new Error();
            const template = document.createElement("template");
            template.innerHTML = await response.text();
            const fragment = template.content.querySelector("[data-topic-dialog-content]");
            if (!fragment) throw new Error();
            if (!current.signal.aborted) {
                body.replaceChildren(fragment);
                message("");
            }
        } catch {
            if (!current.signal.aborted) message("Could not load this dialog. Close it and try again.", true);
        }
    }

    document.addEventListener("click", event => {
        const link = event.target.closest("[data-topic-dialog-url], [data-topic-dialog-page]");
        if (!link || event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey
            || typeof dialog.showModal !== "function") return;
        event.preventDefault();
        if (link.hasAttribute("data-topic-dialog-page")) {
            void load(link.href);
            return;
        }
        if (dialog.open) return;
        // Bootstrap's focus trap must still consider this dialog a descendant of the overview.
        const parent = link.closest(".modal.show") ?? document.body;
        parent.append(dialog);
        heading.textContent = link.dataset.topicDialogTitle;
        dialog.showModal();
        void load(link.dataset.topicDialogUrl);
    });

    close.addEventListener("click", () => dialog.close());
    dialog.addEventListener("keydown", event => {
        if (event.key === "Escape") event.stopPropagation();
    });
    dialog.addEventListener("cancel", event => {
        if (saving) event.preventDefault();
    });
    dialog.addEventListener("close", () => {
        request?.abort();
        body.replaceChildren();
        document.body.append(dialog);
    });

    dialog.addEventListener("submit", async event => {
        const form = event.target.closest("[data-edit-tags]");
        if (!form) return;
        event.preventDefault();
        if (saving) return;

        const textarea = form.elements.tagLines;
        const save = form.querySelector("button[type=submit]");
        const submitted = textarea.value;
        const data = new FormData(form);
        data.set("originalTags", textarea.defaultValue);
        saving = true;
        close.disabled = textarea.disabled = save.disabled = true;
        message("Saving…");
        try {
            const response = await fetch(form.action, { method: "POST", body: new URLSearchParams(data) });
            if (response.status === 409) {
                message("Tags changed elsewhere. Copy your changes and reopen the editor to see the latest tags.", true);
                return;
            }
            if (!response.ok || response.redirected) throw new Error();
            const tags = await response.json();
            const selector = '[data-topic-tag-list="' + CSS.escape(form.dataset.editTags) + '"]';
            document.querySelectorAll(selector).forEach(list => {
                list.replaceChildren(...tags.map(tag => {
                    const item = document.createElement("li");
                    item.className = "badge text-bg-light border text-wrap text-break";
                    item.textContent = tag;
                    return item;
                }));
                list.hidden = tags.length === 0;
            });
            textarea.defaultValue = textarea.value = tags.join("\n");
            message("Tags saved.");
        } catch {
            textarea.value = submitted;
            message("Could not save tags. Your edits are still here.", true);
        } finally {
            close.disabled = textarea.disabled = save.disabled = false;
            saving = false;
        }
    });
})();
