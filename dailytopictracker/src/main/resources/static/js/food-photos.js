// Photo operations are independent of the description draft. Fetch bytes only for the selected file.
window.foodPhotos = (dialog, append) => {
    const panel = dialog.querySelector("[data-photos]");
    const $ = selector => panel.querySelector(selector);
    const picker = $("input[type=file]"), files = $("[data-files]"), status = $("[data-file-status]");
    const frame = $("[data-frame]"), canvas = $("canvas"), selection = $("[data-selection]");
    const zoom = $("input[type=range]"), ocr = $("[data-ocr]"), review = $("[data-review]");
    const language = $("[data-language]"), result = $("textarea");
    const { base, attachments, failed, wait } = dialog.dataset;
    const preview = document.createElement("div");
    preview.style.cssText = "max-height:40vh;overflow:auto";
    panel.append(preview);
    let topic, change, list, image, rotation, anchor, box, request, working = false;
    language.value = document.documentElement.lang.startsWith("tr") || navigator.language.startsWith("tr") ? "tur" : "eng";

    function resetBox() {
        anchor = box = null;
        selection.hidden = ocr.disabled = true;
    }
    function draw() {
        resetBox();
        const w = image.naturalWidth, h = image.naturalHeight;
        const scale = Math.min(1, 6000 / Math.max(w,h), Math.sqrt(16000000 / (w*h)));
        canvas.width = (rotation % 2 ? h : w) * scale;
        canvas.height = (rotation % 2 ? w : h) * scale;
        const ctx = canvas.getContext("2d");
        ctx.fillStyle = "white";
        ctx.fillRect(0,0,canvas.width,canvas.height);
        ctx.translate(canvas.width/2,canvas.height/2);
        ctx.rotate(rotation * Math.PI/2);
        ctx.scale(scale,scale);
        ctx.drawImage(image,-w/2,-h/2);
        zoom.value = 100;
        zoom.oninput();
        $("[data-photo]").hidden = false;
    }
    zoom.oninput = () => frame.style.width = zoom.value + "%";
    $("[data-rotate]").onclick = () => { rotation = (rotation + 1) % 4; draw(); };
    function point(event) {
        const rect = canvas.getBoundingClientRect();
        const clamp = p => Math.max(0, Math.min(1,p));
        return [clamp((event.clientX-rect.left)/rect.width),clamp((event.clientY-rect.top)/rect.height)];
    }
    canvas.onpointerdown = e => {
        if (!e.isPrimary || working) return;
        resetBox();
        canvas.setPointerCapture(e.pointerId);
        anchor = point(e);
    };
    canvas.onpointermove = e => {
        if (!anchor || !e.isPrimary) return;
        const [x,y] = point(e);
        const left = Math.min(x,anchor[0]), top = Math.min(y,anchor[1]);
        const width = Math.abs(x-anchor[0]), height = Math.abs(y-anchor[1]);
        box = [left*canvas.width,top*canvas.height,width*canvas.width,height*canvas.height].map(Math.floor);
        selection.hidden = false;
        selection.style.cssText = "left:"+left*100+"%;top:"+top*100+"%;width:"+width*100+"%;height:"+height*100+"%";
        ocr.disabled = box[2] < 8 || box[3] < 8;
    };
    canvas.onpointerup = e => { canvas.onpointermove(e); anchor = null; };
    canvas.onpointercancel = resetBox;

    async function show() {
        status.textContent = "";
        const file = list[files.selectedIndex];
        preview.replaceChildren();
        $("[data-photo]").hidden = true;
        $("[data-file-actions]").hidden = !file;
        resetBox();
        image = null;
        rotation = 0;
        if (!file) return;
        const url = attachments + "/file/" + file.id;
        $("[data-download]").href = url + "/download";
        if (file.image) {
            image = new Image();
            const current = image;
            image.onload = () => { if (image === current) draw(); };
            image.onerror = () => { if (image === current) status.textContent = failed; };
            image.src = url + "/content";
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

    ocr.onclick = () => run(async () => {
        const [x,y,w,h] = box;
        const scale = Math.min(1, Math.sqrt(4_000_000/(w*h)));
        const crop = document.createElement("canvas");
        crop.width = Math.floor(w*scale);
        crop.height = Math.floor(h*scale);
        const ctx = crop.getContext("2d");
        ctx.drawImage(canvas,x,y,w,h,0,0,crop.width,crop.height);
        const data = ctx.getImageData(0,0,crop.width,crop.height).data;
        const gray = new Uint8Array(data.length/4);
        for (let i=0; i<gray.length; i++)
            gray[i] = (77*data[i*4] + 150*data[i*4+1] + 29*data[i*4+2]) >> 8;
        const params = new URLSearchParams({width:crop.width,height:crop.height,ocrLanguage:language.value});
        const response = await post(base+"/ocr?"+params,gray,{"Content-Type":"application/octet-stream"});
        const text = await response.text();
        if (!text.trim()) { status.textContent = panel.dataset.noText; return; }
        result.value += (result.value ? "\n" : "") + text;
        review.hidden = false;
        result.focus();
    },panel.dataset.noOcr);
    $("[data-append]").onclick = () => {
        if (result.value.trim()) append(result.value);
        review.hidden = true;
        result.value = "";
    };

    function close() {
        request?.abort();
        list = [];
        image = null;
        preview.replaceChildren();
        result.value = "";
        files.replaceChildren();
        canvas.width = canvas.height = 1;
        review.hidden = $("[data-photo]").hidden = $("[data-file-actions]").hidden = true;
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
        close, busy: () => working, unused: () => !!result.value.trim()
    };
};
