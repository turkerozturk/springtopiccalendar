export async function uploadAttachment(form, file) {
    const headers = { "Content-Type": "application/octet-stream", "X-Attachment-Name": encodeURIComponent(file.name),
        "X-Attachment-Modified": String(file.lastModified) };
    if (!window.dttSession) headers[form.dataset.csrfHeader] = form.dataset.csrfToken;
    const write = window.dttSession?.write ?? window.fetch.bind(window);
    const response = await write(form.dataset.upload, { method: "POST", headers, body: file });
    if (response.status !== 201) throw new Error("Upload could not be confirmed");
    return response.json();
}

(() => {
    const form = document.getElementById("attachment-upload");
    if (!form) return;
    const picker = document.getElementById("attachment-files");
    const results = document.getElementById("attachment-upload-results");
    const refresh = document.getElementById("attachment-upload-reload");
    const submit = form.querySelector("button[type='submit']");
    const limit = Number(form.dataset.limit) * 1024 * 1024;

    window.addEventListener("beforeunload", event => {
        if (!picker.files.length) return;
        event.preventDefault();
        event.returnValue = true;
    });

    form.addEventListener("submit", async event => {
        event.preventDefault();
        if (submit.disabled) return;

        const files = Array.from(picker.files);
        results.replaceChildren();
        refresh.hidden = true;
        submit.disabled = true;
        picker.disabled = true;
        let uploaded = 0;
        const failed = new DataTransfer();
        for (const file of files) {
            const result = document.createElement("li");
            result.textContent = file.name + " · Uploading…";
            results.append(result);
            if (file.size > limit) {
                failed.items.add(file);
                result.textContent = file.name + " · Larger than the per-file limit.";
                continue;
            }

            try {
                await uploadAttachment(form, file);
                uploaded++;
                result.textContent = file.name + " · Uploaded.";
            } catch (error) {
                failed.items.add(file);
                if (window.dttSession && error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error, form);
                result.textContent = file.name + " · Upload could not be confirmed.";
            }
        }

        picker.files = failed.files;
        if (uploaded && uploaded === files.length) {
            location.assign(refresh.href);
            return;
        }
        refresh.hidden = uploaded === 0;
        picker.disabled = false;
        submit.disabled = false;
    });
})();
