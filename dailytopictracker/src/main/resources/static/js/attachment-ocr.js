// One selection and recognition pipeline for the food wizard, attachments and Studio.
window.attachmentReader = panel => {
    const $ = selector => panel.querySelector(selector);
    const status = $("[data-read-status]");
    const frame = $("[data-frame]"), canvas = $("canvas"), selection = $("[data-selection]");
    const zoom = $("input[type=range]"), ocr = $("[data-ocr]"), review = $("[data-review]");
    const language = $("[data-language]"), result = $("textarea");
    const controls = panel.closest("[data-photos]") || panel;
    let image, rotation, anchor, box, working = false;
    language.value = (panel.dataset.locale || navigator.language).startsWith("tr") ? "tur" : "eng";
    function resetBox() {
        anchor = box = null;
        selection.hidden = ocr.disabled = true;
    }
    function draw() {
        resetBox();
        const w = image.naturalWidth || image.width, h = image.naturalHeight || image.height;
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

    async function recognize(selected) {
        const [x,y,w,h] = selected;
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
        const response = await window.dttSession.write(panel.dataset.url+"?"+params,{
            method:"POST", body:gray, headers:{"Content-Type":"application/octet-stream"}
        });
        if (!response.ok) throw new Error();
        const text = await response.text();
        status.textContent = "";
        if (!text.trim()) { status.textContent = panel.dataset.noText; return; }
        result.value += (result.value ? "\n" : "") + text;
        review.hidden = false;
        result.focus();
    }
    async function run(selected) {
        if (working || !selected) return;
        working = controls.inert = true;
        status.textContent = panel.dataset.wait;
        try { await recognize(selected); }
        catch (error) {
            status.textContent = panel.dataset.noOcr;
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error,panel);
        } finally { working = controls.inert = false; }
    }
    ocr.onclick = () => run(box);
    $("[data-whole]").onclick = () => run([0,0,canvas.width,canvas.height]);
    $("[data-copy]").onclick = async () => {
        result.focus();
        result.select();
        let ok;
        try {
            await navigator.clipboard.writeText(result.value);
            ok = true;
        } catch {
            // LAN HTTP does not always expose the Clipboard API.
            try { ok = document.execCommand("copy"); } catch { ok = false; }
        }
        status.textContent = ok ? panel.dataset.copied : panel.dataset.manual;
    };

    function clear() {
        image = null;
        rotation = 0;
        resetBox();
        canvas.width = canvas.height = 1;
        $("[data-photo]").hidden = true;
        status.textContent = "";
    }
    function display(source) {
        clear();
        if (typeof source !== "string") { image = source; draw(); return; }
        const next = image = new Image();
        status.textContent = panel.dataset.wait;
        next.onload = () => {
            if (next !== image) return;
            status.textContent = "";
            draw();
        };
        next.onerror = () => { if (next === image) status.textContent = panel.dataset.failed; };
        next.src = source;
    }
    return { display, clear, busy: () => working };
};

window.openAttachmentReader = (trigger, source, name) => {
    const dialog = document.getElementById("attachment-ocr").content.firstElementChild.cloneNode(true);
    dialog.querySelector("[data-name]").textContent = name;
    const reader = window.attachmentReader(dialog.querySelector("[data-reader]"));
    dialog.querySelector("button.btn-close").onclick = () => dialog.close();
    // A nested reader must not dismiss the Bootstrap entry editor on Escape.
    dialog.onkeydown = event => { if (event.key === "Escape") event.stopPropagation(); };
    dialog.onclose = () => { reader.clear(); dialog.remove(); };
    (trigger.closest(".modal.show") || document.body).append(dialog);
    dialog.showModal();
    reader.display(source);
};
document.addEventListener("click", event => {
    const button = event.target.closest("[data-read-image]");
    if (button) window.openAttachmentReader(button, button.dataset.readImage, button.dataset.name);
});
