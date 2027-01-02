import { uploadAttachment } from "./attachment-upload.js?v=2";

// The file picker stays mounted while the list, preview or note is being read.
class EntryFiles extends HTMLElement {
    connectedCallback() {
        if (this.picker) return;
        const get = selector => this.querySelector(selector);
        this.style.display = "block";
        this.picker = get("input[type=file]");
        this.send = get("[data-send-files]");
        this.clear = get("[data-clear-files]");
        this.manage = get("[data-manage-files]");
        this.list = get("[data-file-list]");
        this.results = get("[data-file-results]");
        this.viewer = get("[data-file-viewer]");
        this.fileTitle = get("[data-file-title]");
        this.preview = get("[data-file-preview]");
        this.busy = false;
        this.picker.addEventListener("change", () => {
            this.results.replaceChildren();
            this.controls();
        });
        this.clear.addEventListener("click", () => {
            this.picker.value = "";
            this.results.replaceChildren();
            this.controls();
        });
        this.send.addEventListener("click", () => void this.upload());
        get("[data-hide-files]").addEventListener("click", () => this.collapse());
        get("[data-hide-preview]").addEventListener("click", () => this.hidePreview());
        this.addEventListener("click", event => {
            const page = event.target.closest("[data-file-page]");
            if (page) void this.load(page.dataset.filePage);
            const link = event.target.closest("[data-preview-file]");
            if (link && !event.ctrlKey && !event.metaKey && !event.shiftKey) {
                event.preventDefault();
                this.file = link.href;
                this.fileTitle.textContent = link.querySelector("[data-name]").textContent;
                void this.showPreview("auto");
            }
            if (event.target.dataset.mode) void this.showPreview(event.target.dataset.mode);
        });
        window.addEventListener("beforeunload", event => {
            if (!this.pending) return;
            event.preventDefault();
            event.returnValue = true;
        });
    }

    get pending() { return this.busy || Boolean(this.picker.files.length); }

    controls() {
        this.picker.disabled = this.busy;
        this.send.disabled = this.busy || !this.pending;
        this.clear.hidden = this.busy || !this.pending;
        this.querySelector("[data-files-pending]").hidden = !this.pending;
        this.dispatchEvent(new Event("entry-files-change", { bubbles: true }));
    }

    open(entryId) {
        this.url = this.dataset.base + entryId;
        this.dataset.upload = this.url + "/file";
        this.manage.href = this.url;
        this.hidden = false;
        this.controls();
        void this.load();
    }

    collapse() {
        this.hidden = true;
        this.listRequest?.abort();
        this.hidePreview();
        this.controls();
    }

    reset() {
        this.picker.value = "";
        this.list.replaceChildren();
        this.results.replaceChildren();
        this.collapse();
    }

    hidePreview() {
        this.previewRequest?.abort();
        this.viewer.hidden = true;
        this.preview.replaceChildren();
    }

    async fragment(url, signal, target, selector) {
        target.textContent = "Loading…";
        try {
            const response = await fetch(url, { cache: "no-store", redirect: "error", signal });
            if (!response.ok) throw new Error();
            const template = document.createElement("template");
            template.innerHTML = await response.text();
            const content = template.content.querySelector(selector);
            if (!content) throw new Error();
            if (signal.aborted) return;
            target.replaceChildren(content);
            return content;
        } catch {
            if (!signal.aborted) target.textContent = "Could not load the attachment. Close this section and try again.";
        }
    }

    async load(before = "") {
        this.listRequest?.abort();
        this.hidePreview();
        this.listRequest = new AbortController();
        const result = await this.fragment(this.url + "/panel" + (before ? "?before=" + encodeURIComponent(before) : ""),
            this.listRequest.signal, this.list, "[data-file-count]");
        if (result) this.dispatchEvent(new CustomEvent("entry-files-count", { detail: Number(result.dataset.fileCount) }));
    }

    async showPreview(mode) {
        this.previewRequest?.abort();
        this.previewRequest = new AbortController();
        const { signal } = this.previewRequest;
        this.viewer.hidden = false;
        await this.fragment(this.file + "?embedded=true&mode=" + encodeURIComponent(mode), signal, this.preview, "[data-file-content]");
        if (signal.aborted) return;
        const reveal = () => this.viewer.scrollIntoView({ block: "nearest" });
        const image = this.preview.querySelector("img");
        if (image && !image.complete) image.addEventListener("load", reveal, { once: true, signal });
        reveal();
    }

    async upload() {
        if (this.busy || !this.pending) return;
        this.busy = true;
        this.controls();
        this.results.replaceChildren();
        const failed = new DataTransfer();
        const files = Array.from(this.picker.files);
        try {
            for (const file of files) {
                const item = document.createElement("li");
                this.results.append(item);
                item.textContent = file.name + " · Uploading…";
                if (file.size > Number(this.dataset.limit) * 1024 * 1024) {
                    failed.items.add(file);
                    item.textContent = file.name + " · Larger than the per-file limit.";
                    continue;
                }
                try {
                    await uploadAttachment(this, file);
                    item.textContent = file.name + " · Uploaded.";
                } catch (error) {
                    failed.items.add(file);
                    item.textContent = file.name + " · Upload not confirmed. Check the list before retrying.";
                    if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error, this);
                }
            }
            this.picker.files = failed.files;
            if (failed.files.length < files.length) await this.load();
        } finally {
            this.busy = false;
            this.controls();
        }
    }
}

customElements.define("dtt-entry-files", EntryFiles);

const toggle = document.querySelector("[data-entry-files-open]");
if (toggle) {
    const files = document.getElementById("entry-attachments");
    files.addEventListener("entry-files-change", () => {
        toggle.setAttribute("aria-expanded", String(!files.hidden));
        toggle.classList.toggle("active", !files.hidden);
    });
    toggle.addEventListener("click", event => {
        if (event.ctrlKey || event.metaKey || event.shiftKey) return;
        event.preventDefault();
        if (!files.hidden) files.collapse();
        else files.open(toggle.dataset.entryFilesOpen);
    });
    if (location.hash === "#entry-attachments") {
        files.open(toggle.dataset.entryFilesOpen);
        files.scrollIntoView({ block: "nearest" });
    }
    document.querySelector("form.entry-form-card")?.addEventListener("submit", event => {
        if (!files.pending) return;
        event.preventDefault();
        event.stopImmediatePropagation();
        if (files.hidden) files.open(toggle.dataset.entryFilesOpen);
        files.scrollIntoView({ block: "nearest" });
        if (!files.busy) files.send.focus();
    }, true);
}
