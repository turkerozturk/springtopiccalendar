// Photo operations are independent of the description draft. Fetch bytes only for the selected file.
window.foodPhotos = (dialog, append) => {
    const panel = dialog.querySelector("[data-photos]");
    const $ = selector => panel.querySelector(selector);
    const picker = $("input[type=file]"), files = $("[data-files]"), status = $("[data-file-status]");
    const reader = window.attachmentReader($("[data-reader]"));
    const review = $("[data-review]"), result = $("textarea");
    const { base, attachments, failed, wait } = dialog.dataset;
    const preview = document.createElement("div");
    preview.style.cssText = "max-height:40vh;overflow:auto";
    panel.append(preview);
    let topic, change, list, request, working = false;

    async function show() {
        status.textContent = "";
        const file = list[files.selectedIndex];
        preview.replaceChildren();
        $("[data-file-actions]").hidden = !file;
        reader.clear();
        if (!file) return;
        const url = attachments + "/file/" + file.id;
        $("[data-download]").href = url + "/download";
        if (file.image) {
            reader.display(url + "/content");
        } else {
            const source = list;
            try {
                const response = await fetch(url+"?embedded=true", {redirect:"error",signal:request.signal});
                const html = document.createElement("template");
                html.innerHTML = await response.text();
                const content = html.content.querySelector("[data-file-content]");
                if (!content) throw new Error();
                if (source === list && file === list[files.selectedIndex]) preview.replaceChildren(content);
            } catch { if (source === list && file === list[files.selectedIndex]) status.textContent = failed; }
        }
    }
    async function load(preferred) {
        request?.abort();
        request = new AbortController();
        const signal = request.signal;
        const next = [];
        let before;
        do {
            const response = await fetch(base+"/"+topic+"/files"+(before ? "?before="+before : ""),
                { cache:"no-store", redirect:"error", signal });
            if (!response.ok) throw new Error();
            const page = await response.json();
            next.push(...page.items);
            before = page.older;
        } while (before && !signal.aborted);
        if (signal.aborted) return;
        list = next;
        files.replaceChildren(...list.map(file => new Option(file.name,file.id)));
        if (!list.length) files.add(new Option(panel.dataset.empty,""));
        files.disabled = !list.length;
        files.value = (list.find(f => f.id === preferred) || list.find(f => f.image) || list[0])?.id ?? "";
        change?.(list.length);
        void show();
    }
    async function run(task, message = failed) {
        if (working) return;
        working = panel.inert = true;
        status.textContent = wait;
        try {
            await task();
            if (status.textContent === wait) status.textContent = "";
        } catch (e) {
            status.textContent = message;
            if (e instanceof window.dttSession.SessionExpired) window.dttSession.notice(e,dialog);
        } finally { working = panel.inert = false; }
    }
    async function post(url,body,headers) {
        const res = await window.dttSession.write(url,{ method:"POST", body, headers });
        if (!res.ok) throw new Error();
        return res;
    }
    files.onchange = show;
    $("[data-add]").onclick = () => picker.click();
    picker.onchange = () => {
        const batch = [...picker.files];
        picker.value = "";
        if (!batch.length) return;
        void run(async () => {
            let last;
            try {
                for (const file of batch) {
                    const res = await post(attachments+"/topic/"+topic+"/file",file,{
                        "Content-Type":"application/octet-stream","X-Attachment-Name":encodeURIComponent(file.name),
                        "X-Attachment-Modified":String(file.lastModified)
                    });
                    last = (await res.json()).id;
                }
            } finally { await load(last); }
        });
    };
    $("[data-remove]").onclick = () => {
        const file = list[files.selectedIndex];
        if (!file || !confirm(panel.dataset.delete+"\n"+file.name)) return;
        void run(async () => {
            await post(base+"/"+topic+"/files/"+file.id+"/delete");
            await load();
        });
    };

    $("[data-append]").onclick = () => {
        if (result.value.trim()) append(result.value);
        review.hidden = true;
        result.value = "";
    };

    function close() {
        request?.abort();
        list = [];
        reader.clear();
        preview.replaceChildren();
        result.value = "";
        files.replaceChildren();
        review.hidden = $("[data-file-actions]").hidden = true;
        status.textContent = "";
    }
    return {
        open(id, changed) {
            close();
            if (!id) return;
            topic = id;
            change = changed;
            const initial = load();
            const signal = request.signal;
            initial.catch(() => { if (!signal.aborted) status.textContent = failed; });
        },
        close, busy: () => working || reader.busy(), unused: () => !!result.value.trim()
    };
};
