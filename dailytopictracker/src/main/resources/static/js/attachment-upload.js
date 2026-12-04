export async function uploadAttachment(form, file) {
    const response = await fetch(form.dataset.upload, {
        method: "POST",
        headers: { "Content-Type": "application/octet-stream", "X-Attachment-Name": encodeURIComponent(file.name),
            "X-Attachment-Modified": String(file.lastModified), [form.dataset.csrfHeader]: form.dataset.csrfToken },
        body: file
    });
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

    form.addEventListener("submit", async event => {
        event.preventDefault();
        if (submit.disabled) return;

        const files = Array.from(picker.files);
        results.replaceChildren();
        refresh.hidden = true;
        submit.disabled = true;
        picker.disabled = true;
        let uploaded = 0;
        for (const file of files) {
            const result = document.createElement("li");
            result.textContent = file.name + " · Uploading…";
            results.append(result);
            if (file.size > limit) {
                result.textContent = file.name + " · Larger than the per-file limit.";
                continue;
            }

            try {
                await uploadAttachment(form, file);
                uploaded++;
                result.textContent = file.name + " · Uploaded.";
            } catch {
                result.textContent = file.name + " · Upload could not be confirmed.";
            }
        }

        if (uploaded && uploaded === files.length) {
            location.assign(refresh.href);
            return;
        }
        refresh.hidden = uploaded === 0;
        picker.value = "";
        picker.disabled = false;
        submit.disabled = false;
    });
})();
