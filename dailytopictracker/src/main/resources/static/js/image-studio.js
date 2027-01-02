(() => {
    "use strict";
    const el = id => document.getElementById(id);
    const t = el("studio").dataset, url = t.url, dialog = el("editor");
    const cfg = new URLSearchParams(location.search);
    const day = new Intl.DateTimeFormat(document.documentElement.lang, {timeZone:t.zone, dateStyle:"medium"});
    const kinds = Object.fromEntries(Array.from(el("kind").options, o => [o.value, o.text]));
    if (cfg.has("owner") && cfg.has("kind")) {
        el("kind").querySelector('[value="item"]').hidden = false;
        el("kind").value = "item";
    }
    const make = (tag, text, style) => {
        const node = document.createElement(tag);
        if (text) node.textContent = text;
        if (style) node.className = style;
        return node;
    };
    const fold = text => text.toLowerCase().normalize("NFD").replace(/\p{M}/gu,"").replaceAll("ı","i");
    let catalog = [], page = 0;
    let grid = cfg.get("view") === "gallery", visible = [], selected;
    const viewer = el("viewer"), large = el("large");
    const stamp = new Intl.DateTimeFormat(document.documentElement.lang, {
        timeZone:t.zone, dateStyle:"medium", timeStyle:"medium"
    });
    function info(show) {
        el("studio").classList.toggle("hide-info", !show);
        for (const control of document.querySelectorAll("[data-info]")) control.checked = show;
    }
    try { info(localStorage.getItem("dtt.gallery.details") !== "off"); } catch {}
    for (const control of document.querySelectorAll("[data-info]")) control.onchange = () => {
        info(control.checked);
        try { localStorage.setItem("dtt.gallery.details", control.checked ? "on" : "off"); } catch {}
    };

    function details(row, host) {
        const file = make("a",row.filename), owner = make("a",row.title || "#"+row.owner);
        file.href = url+"file/"+row.id;
        owner.href = t.root + row.ownerPath.slice(1);
        host.replaceChildren(owner, make("small", kinds[row.kind]+" #"+row.owner+
            (row.day != null ? " · "+day.format(row.day) : "")),file,
            make("small","#"+row.id+" · "+Math.ceil(row.size/1024)+" KiB · "+stamp.format(row.uploaded)));
        if (row.modified != null) host.append(make("small",t.modified+" · "+stamp.format(row.modified)));
        if (row.tags.length) host.append(make("small",row.tags.join(" · ")));
    }

    // Decode only visible originals, at most two at once. Retain just small canvases in the grid.
    let pending = [], loading = 0;
    const observe = new IntersectionObserver(entries => {
        for (const e of entries) if (e.isIntersecting) {
            observe.unobserve(e.target);
            pending.push(e.target);
        }
        pump();
    }, {rootMargin:"200px"});
    function pump() {
        while (loading < 2 && pending.length) {
            const button = pending.shift();
            if (!button.isConnected) continue;
            const img = new Image();
            loading++;
            img.onload = img.onerror = () => {
                try {
                    if (!button.isConnected || !img.naturalWidth) return;
                    const thumb = make("canvas"), scale = Math.min(1,400/Math.max(img.naturalWidth,img.naturalHeight));
                    thumb.width = Math.max(1,Math.round(img.naturalWidth*scale));
                    thumb.height = Math.max(1,Math.round(img.naturalHeight*scale));
                    thumb.getContext("2d").drawImage(img,0,0,thumb.width,thumb.height);
                    button.replaceChildren(thumb);
                } finally {
                    if (!button.firstElementChild) button.textContent = t.unavailable;
                    loading--;
                    pump();
                }
            };
            img.src = button.dataset.source;
        }
    }
    function tile(row,index) {
        const card = make("article"), preview = make("button",t.loading), meta = make("div","","gallery-info");
        preview.title = row.filename;
        preview.setAttribute("aria-label", row.filename+" #"+row.id);
        preview.dataset.source = url+"file/"+row.id+"/content";
        preview.onclick = () => inspect(index);
        details(row,meta);
        card.append(preview,meta);
        el("gallery").append(card);
        observe.observe(preview);
    }

    function zoomViewer(on) {
        large.classList.toggle("zoomed",on);
        el("lightbox").scrollTo(0,0);
        el("zoomImage").textContent = on ? el("fit").textContent : "100%";
    }
    function inspect(index) {
        const row = visible[index];
        if (!row) return;
        selected = index;
        const path = url+"file/"+row.id;
        el("position").textContent = (index+1)+" / "+visible.length;
        el("backImage").disabled = !index;
        el("forwardImage").disabled = index === visible.length-1;
        el("getImage").href = path+"/download";
        el("editImage").onclick = () => open(row);
        el("readImage").onclick = e => window.openAttachmentReader(e.currentTarget,large,row.filename);
        el("readImage").disabled = el("zoomImage").disabled = true;
        large.nextElementSibling.hidden = true;
        large.hidden = true;
        large.onload = () => { large.hidden = el("readImage").disabled = el("zoomImage").disabled = false; };
        large.onerror = () => { large.nextElementSibling.hidden = false; };
        large.alt = row.filename;
        large.src = path+"/content";
        zoomViewer(false);
        details(row,el("details"));
        if (!viewer.open) viewer.showModal();
    }
    viewer.querySelector(".btn-close").onclick = () => viewer.close();
    viewer.onclose = () => large.removeAttribute("src");
    el("zoomImage").onclick = large.onclick = () => zoomViewer(!large.classList.contains("zoomed"));
    el("backImage").onclick = () => inspect(selected-1);
    el("forwardImage").onclick = () => inspect(selected+1);
    viewer.onkeydown = e => {
        if (e.key === "ArrowLeft" || e.key === "ArrowRight") {
            e.preventDefault();
            inspect(selected+(e.key === "ArrowLeft" ? -1 : 1));
        }
    };
    for (const id of ["gridView","tableView"]) el(id).onclick = () => {
        grid = id === "gridView";
        page = 0;
        const address = new URL(location.href);
        if (grid) address.searchParams.set("view","gallery"); else address.searchParams.delete("view");
        address.searchParams.delete("id");
        window.history.replaceState(null,"",address);
        list();
    };

    function list() {
        const pageSize = grid ? 36 : 20;
        const tag = el("imageTag").value;
        el("gridView").setAttribute("aria-pressed",String(grid));
        el("tableView").setAttribute("aria-pressed",String(!grid));
        el("infoToggle").hidden = el("gallery").hidden = !grid;
        document.querySelector(".image-list").hidden = grid;
        const term = fold(el("query").value.trim()), kind = el("kind").value;
        const found = catalog.filter(row => (kind === "item" ?
            row.kind === cfg.get("kind") && String(row.owner) === cfg.get("owner") : !kind || kind === row.kind)
            && (!tag || row.tags.includes(tag)) && fold(row.title+" "+row.filename).includes(term));
        const order = el("order").value;
        if (order === "oldest") found.reverse();
        if (order === "alpha" || order === "file") {
            const names = new Intl.Collator(document.documentElement.lang, {numeric:true,sensitivity:"base"});
            const key = order === "file" ? "filename" : "title";
            found.sort((a,b) => names.compare(a[key],b[key]));
        }
        const start = page*pageSize, end = Math.min(start+pageSize,found.length);
        el("count").textContent = found.length ? (start+1)+"–"+end+" / "+found.length : t.empty;
        el("prev").disabled = !page;
        el("next").disabled = end >= found.length;
        const rows = el("rows");
        rows.replaceChildren();
        rows.closest(".image-list").scrollTop = 0;
        observe.disconnect();
        pending = [];
        el("gallery").replaceChildren();
        visible = found.slice(start,end);
        if (grid) return visible.forEach(tile);
        for (const row of visible) {
            const tr = rows.insertRow(), preview = make("button"), thumb = make("img");
            thumb.loading = "lazy";
            thumb.alt = t.edit+" · "+row.filename;
            thumb.src = url+"file/"+row.id+"/content";
            preview.append(thumb);
            preview.onclick = () => open(row);
            tr.insertCell().append(preview);
            const file = make("a", row.filename);
            file.href = url+"file/"+row.id;
            tr.insertCell().append(file,make("small",row.mime+" · #"+row.id));
            const owner = make("a",row.title || "#"+row.owner);
            owner.href = url+row.kind+"/"+row.owner;
            tr.insertCell().append(owner,make("small",kinds[row.kind]+" #"+row.owner+(row.day != null ? " · "+day.format(row.day) : "")));
            tr.insertCell().textContent = Math.ceil(row.size/1024)+" KiB";
            tr.insertCell().textContent = day.format(row.uploaded);
            const edit = make("button", t.edit, "btn btn-sm btn-outline-primary");
            edit.onclick = preview.onclick;
            const link = make("a", " ↓", "btn btn-sm");
            link.href = url+"file/"+row.id+"/download";
            link.title = t.download;
            link.setAttribute("aria-label",t.download);
            const read = make("button","OCR","btn btn-sm btn-outline-secondary ms-1");
            read.title = t.read;
            read.dataset.readImage = thumb.src;
            read.dataset.name = row.filename;
            tr.insertCell().append(edit,read,link);
        }
    }

    async function load() {
        el("retry").hidden = true;
        try {
            const response = await fetch(url+"images/catalog",{cache:"no-store"});
            if (!response.ok) throw new Error();
            catalog = await response.json();
            const tags = [...new Set(catalog.flatMap(row => row.tags))];
            tags.sort((a,b) => a.localeCompare(b,document.documentElement.lang));
            for (const tag of tags) el("imageTag").add(new Option(tag,tag));
            list();
            if (cfg.has("id")) {
                const row = catalog.find(r => String(r.id) === cfg.get("id"));
                if (row) open(row);
                else el("count").textContent = t.error;
            }
        } catch {
            el("count").textContent = t.error;
            el("retry").hidden = false;
        }
    }
    el("retry").onclick = load;
    for (const key of ["query","kind","order","imageTag"]) el(key).oninput = () => { page=0; list(); };
    el("prev").onclick = () => { page--; list(); };
    el("next").onclick = () => { page++; list(); };

    const canvas = el("surface"), stage = el("stage");
    el("readEdit").onclick = event => {
        const snapshot = make("canvas");
        const scale = Math.min(1,6000/Math.max(width,height),Math.sqrt(16000000/(width*height)));
        snapshot.width = Math.max(1,Math.floor(width*scale));
        snapshot.height = Math.max(1,Math.floor(height*scale));
        paint(snapshot,false,true);
        window.openAttachmentReader(event.currentTarget,snapshot,current.filename);
    };
    const modes = dialog.querySelectorAll("[data-mode]");
    let source, current, mode, history, frame, drag, width, height, zoom, changed, saving;
    const clamp = (n,lo,hi) => Math.min(Math.max(n,lo),hi);
    function status(text, error=false) {
        el("message").classList.toggle("error",error);
        el("message").textContent = text;
    }
    function close() {
        if (saving || (changed && !confirm(t.discard))) return;
        dialog.close();
        current = source = drag = null;
        canvas.width = canvas.height = 1;
    }
    dialog.oncancel = e => { e.preventDefault(); close(); };
    dialog.querySelector(".btn-close").onclick = close;
    window.addEventListener("beforeunload", e => {
        if (dialog.open && (changed || saving)) { e.preventDefault(); e.returnValue = ""; }
    });
    async function open(row) {
        current = row;
        changed = saving = false;
        el("filename").textContent = row.title+" · "+row.filename;
        el("pixels").textContent = "";
        el("tools").disabled = true;
        status(t.loading);
        dialog.showModal();
        const image = new Image();
        image.src = url+"file/"+row.id+"/content";
        source = image;
        try {
            await image.decode();
            if (source !== image) return;
            el("tools").disabled = false;
            reset();
        } catch { if (source === image) status(t.error,true); }
    }
    function reset() {
        history = [];
        frame = drag = null;
        el("dpi").value = 96;
        el("lock").checked = true;
        el("format").value = current.mime === "image/jpeg" ? "JPEG" : "PNG";
        el("caption").value = "";
        el("stroke").value = Math.max(2,Math.round(Math.max(source.naturalWidth,source.naturalHeight)/240));
        changed = false;
        status("");
        dimensions();
        select("crop");
    }
    function measure() {
        const w = +el("width").value, h = +el("height").value, dpi = +el("dpi").value;
        el("printSize").textContent = dpi > 0 ? (2.54*w/dpi).toFixed(2)+" × "+(2.54*h/dpi).toFixed(2)+" cm" : "";
    }
    function dimensions() {
        const last = history[history.length-1];
        width = last?.width ?? source.naturalWidth;
        height = last?.height ?? source.naturalHeight;
        el("width").value = width;
        el("height").value = height;
        zoom = 1;
        measure();
        fit();
    }
    function fit() {
        if (!source || !dialog.open || el("tools").disabled) return;
        const ratio = Math.min((stage.clientWidth-4)/width,(stage.clientHeight-4)/height)*zoom;
        canvas.style.width = Math.max(1,width*ratio)+"px";
        canvas.style.height = Math.max(1,height*ratio)+"px";
        const pixels = Math.min(1,ratio*devicePixelRatio,3000/Math.max(width,height));
        canvas.width = Math.max(1,Math.round(width*pixels));
        canvas.height = Math.max(1,Math.round(height*pixels));
        refresh();
    }
    new ResizeObserver(fit).observe(stage);
    // Commit the visible crop before accepting an explicit output size.
    for (const key of ["width","height"]) el(key).onfocus = () => crop();
    for (const key of ["width","height","dpi","format"]) el(key).oninput = () => {
        if (el("lock").checked && key === "width") el("height").value = Math.max(1,Math.round(el(key).value*height/width));
        if (el("lock").checked && key === "height") el("width").value = Math.max(1,Math.round(el(key).value*width/height));
        changed = true;
        measure();
    };

    function annotate(ctx,m) {
        ctx.strokeStyle = ctx.fillStyle = m.color;
        ctx.lineCap = ctx.lineJoin = "round";
        ctx.lineWidth = m.stroke;
        if (m.mode === "text") {
            ctx.font = "bold "+(m.stroke*6)+"px sans-serif";
            ctx.textBaseline = "top";
            ctx.fillText(m.text,m.x,m.y);
        } else if (m.mode === "box") ctx.strokeRect(m.x,m.y,m.u-m.x,m.v-m.y);
        else {
            ctx.beginPath();
            ctx.moveTo(m.x,m.y);
            ctx.lineTo(m.u,m.v);
            if (m.mode === "arrow") {
                const a = Math.atan2(m.v-m.y,m.u-m.x);
                const len = Math.min(m.stroke*5,Math.hypot(m.u-m.x,m.v-m.y)*.5);
                for (const side of [-.55,.55]) {
                    ctx.moveTo(m.u,m.v);
                    ctx.lineTo(m.u-len*Math.cos(a+side),m.v-len*Math.sin(a+side));
                }
            }
            ctx.stroke();
        }
    }

    // Compose operations on the original pixels. No full-size bitmap per undo step.
    function paint(target, preview, jpeg=false) {
        const ctx = target.getContext("2d");
        ctx.clearRect(0,0,target.width,target.height);
        ctx.save();
        if (jpeg) { ctx.fillStyle = "white"; ctx.fillRect(0,0,target.width,target.height); }
        ctx.scale(target.width/width,target.height/height);
        ctx.imageSmoothingQuality = preview ? "low" : "high";
        const marks = [];
        for (let i=history.length-1;i>=0;i--) {
            const op = history[i];
            if (op.mode === "crop") ctx.translate(-op.x,-op.y);
            else if (op.mode === "rotate") {
                ctx.translate(op.right ? op.width : 0,op.right ? 0 : op.height);
                ctx.rotate(op.right ? Math.PI/2 : -Math.PI/2);
            } else marks.push([op,ctx.getTransform()]);
        }
        ctx.drawImage(source,0,0);
        for (const [op,matrix] of marks.reverse()) {
            ctx.setTransform(matrix);
            annotate(ctx,op);
        }
        ctx.restore();
        if (!preview) return;
        ctx.save();
        ctx.scale(target.width/width,target.height/height);
        if (drag && mode !== "crop") annotate(ctx,drag);
        if (frame) {
            const {x,y,u,v} = frame;
            const unit = width/canvas.getBoundingClientRect().width;
            ctx.fillStyle = "#071723a0";
            ctx.beginPath();
            ctx.rect(0,0,width,height);
            ctx.rect(x,y,u-x,v-y);
            ctx.fill("evenodd");
            ctx.strokeStyle = "#ffc458";
            ctx.lineWidth = 2*unit;
            ctx.strokeRect(x,y,u-x,v-y);
            ctx.fillStyle = "#fff";
            for (const a of [x,(x+u)/2,u]) for (const b of [y,(y+v)/2,v])
                if (a===x || a===u || b===y || b===v) ctx.fillRect(a-4*unit,b-4*unit,8*unit,8*unit);
        }
        ctx.restore();
    }

    function refresh() {
        el("pixels").textContent = width+" × "+height+" px"+(frame ? " → "+(frame.u-frame.x)+" × "+(frame.v-frame.y) : "");
        el("undo").disabled = !frame && !history.length;
        el("apply").hidden = !frame;
        el("hint").hidden = mode !== "crop";
        el("draw").hidden = mode === "crop" || mode === "text";
        el("caption").hidden = mode !== "text";
        paint(canvas,true);
    }
    function commit(op) {
        history.push({width,height,...op});
        changed = true;
        status("");
        if (op.mode === "crop" || op.mode === "rotate") dimensions();
        else refresh();
    }
    function crop() {
        if (!frame) return;
        const {x,y,u,v} = frame;
        frame = null;
        commit({mode:"crop",x,y,width:u-x,height:v-y});
    }
    function select(tool) {
        if (tool !== "crop") crop();
        mode = tool;
        for (const b of modes) b.setAttribute("aria-pressed",String(b.dataset.mode===tool));
        refresh();
        if (tool === "text") el("caption").focus();
    }
    for (const b of modes) b.onclick = () => select(b.dataset.mode);
    el("apply").onclick = crop;
    el("undo").onclick = () => {
        if (frame) { frame = null; refresh(); return; }
        const op = history.pop();
        if (op?.mode === "rotate" || op?.mode === "crop") dimensions();
        else refresh();
        changed = true;
    };
    el("reset").onclick = () => { if (!changed || confirm(t.discard)) reset(); };
    for (const key of ["left","right"]) el(key).onclick = () => {
        crop();
        commit({mode:"rotate",right:key==="right",width:height,height:width});
    };
    for (const key of ["fit","minus","plus"]) el(key).onclick = () => {
        zoom = key === "fit" ? 1 : clamp(zoom*(key==="plus"?1.5:1/1.5),.3,12);
        fit();
    };

    function point(e) {
        const rect = canvas.getBoundingClientRect();
        return [clamp(Math.round((e.clientX-rect.left)*width/rect.width),0,width),
                clamp(Math.round((e.clientY-rect.top)*height/rect.height),0,height)];
    }
    canvas.onpointerdown = e => {
        if (drag || saving || e.button !== 0 || !e.isPrimary || el("tools").disabled) return;
        const [x,y] = point(e);
        const stroke = clamp(+el("stroke").value,1,200);
        const mark = {x,y,u:x,v:y,mode,stroke,color:el("ink").value,text:el("caption").value};
        if (mode === "text") {
            if (mark.text.trim()) commit(mark);
            else el("caption").focus();
            return;
        }
        const r = frame, reach = 14*width/canvas.getBoundingClientRect().width;
        if (r && x>=r.x-reach && y>=r.y-reach && x<=r.u+reach && y<=r.v+reach) {
            const rx = Math.min(reach,(r.u-r.x)/3), ry = Math.min(reach,(r.v-r.y)/3);
            mark.horizontal = x<=r.x+rx ? -1 : x>=r.u-rx ? 1 : 0;
            mark.vertical = y<=r.y+ry ? -1 : y>=r.v-ry ? 1 : 0;
        }
        drag = {...mark,original:r,id:e.pointerId};
        canvas.setPointerCapture(e.pointerId);
    };
    function move(e) {
        if (!drag || drag.id !== e.pointerId) return;
        const [u,v] = point(e), {x,y,original:r,horizontal:h,vertical:k} = drag;
        if (mode !== "crop") Object.assign(drag,{u,v});
        else if (h === undefined) frame = x===u || y===v ? r :
            {x:Math.min(x,u),y:Math.min(y,v),u:Math.max(x,u),v:Math.max(y,v)};
        else if (!h && !k) {
            const dx = clamp(u-x,-r.x,width-r.u), dy = clamp(v-y,-r.y,height-r.v);
            frame = {x:r.x+dx,y:r.y+dy,u:r.u+dx,v:r.v+dy};
        } else {
            frame = {...r};
            if (h<0) frame.x = clamp(r.x+u-x,0,r.u-1);
            if (h>0) frame.u = clamp(r.u+u-x,r.x+1,width);
            if (k<0) frame.y = clamp(r.y+v-y,0,r.v-1);
            if (k>0) frame.v = clamp(r.v+v-y,r.y+1,height);
        }
        refresh();
    }
    canvas.onpointermove = move;
    canvas.onpointerup = e => {
        if (!drag || drag.id !== e.pointerId) return;
        move(e);
        const mark = drag;
        drag = null;
        if (mode !== "crop") commit(mark);
        else { changed = true; refresh(); }
    };
    canvas.onlostpointercapture = () => {
        if (drag) { frame = drag.original; drag = null; refresh(); }
    };

    async function output(upload) {
        if (saving) return;
        crop();
        const w = +el("width").value, h = +el("height").value, dpi = +el("dpi").value;
        if (!["width","height","dpi"].every(k => el(k).checkValidity()) || w*h > 32000000) {
            status(t.bounds,true);
            return;
        }
        const format = el("format").value, jpeg = format === "JPEG";
        const name = Array.from(current.filename.replace(/\.[^.]*$/,"")).slice(0,100).join("")+
            "-edit-"+Date.now()+(jpeg ? ".jpg" : ".png");
        saving = el("tools").disabled = true;
        status(t.wait);
        const target = make("canvas");
        try {
            target.width = w;
            target.height = h;
            paint(target,false,jpeg);
            const image = await new Promise(resolve => target.toBlob(resolve,jpeg?"image/jpeg":"image/png",.94));
            const data = window.dttImageDensity(new Uint8Array(await image.arrayBuffer()),format,dpi);
            const file = new Blob([data],{type:image.type});
            if (!upload) {
                const a = make("a");
                a.href = URL.createObjectURL(file);
                a.download = name;
                a.click();
                setTimeout(() => URL.revokeObjectURL(a.href),30000);
                status("");
                return;
            }
            if (file.size > +t.limit*1024*1024) { status(t.big,true); return; }
            const response = await window.dttSession.write(url+current.kind+"/"+current.owner+"/file", {
                method:"POST", body:file, headers:{
                    "Content-Type":"application/octet-stream", "X-Attachment-Name":encodeURIComponent(name),
                    "X-Attachment-Modified":String(Date.now())
                }
            });
            if (response.status !== 201) throw new Error();
            const saved = await response.json();
            catalog.unshift({...current,id:saved.id,filename:saved.filename,mime:file.type,
                uploaded:Date.now(),modified:Date.now(),size:file.size});
            changed = false;
            list();
            if (viewer.open) {
                const index = visible.findIndex(item => item.id === current.id);
                if (index >= 0) inspect(index); else viewer.close();
            }
            const link = make("a",t.saved+" · "+saved.filename);
            link.href = url+"file/"+saved.id;
            link.target = "_blank";
            link.rel = "noopener";
            el("message").replaceChildren(link);
        } catch (error) {
            status(t.failed,true);
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error,dialog);
        } finally {
            target.width = target.height = 1;
            saving = el("tools").disabled = false;
        }
    }
    el("save").onclick = () => output(true);
    el("download").onclick = () => output(false);
    load();
})();
