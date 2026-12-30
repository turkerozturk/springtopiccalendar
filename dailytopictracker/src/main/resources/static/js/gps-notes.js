(() => {
    function points(note) {
        const result = [];
        for (const line of note.split(/\r?\n/)) {
            const m = line.trim().match(/^gpscoordinates:\s+(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d)\s+([+-]?\d+(?:\.\d+)?)\s+([+-]?\d+(?:\.\d+)?)$/i);
            if (m && Math.abs(+m[2]) <= 90 && Math.abs(+m[3]) <= 180) result.push(m.slice(1));
        }
        return result;
    }
    function append(note, date, lat, lon) {
        const pad = x => String(x).padStart(2, "0");
        const stamp = [date.getFullYear(), pad(date.getDate()), pad(date.getMonth()+1)].join("-")
            + " " + [date.getHours(), date.getMinutes(), date.getSeconds()].map(pad).join(":");
        return note + (note && !note.endsWith("\n") ? "\n" : "") +
            "gpscoordinates: " + stamp + " " + lat.toFixed(6) + " " + lon.toFixed(6);
    }
    if (typeof document === "undefined") { module.exports = {points, append}; return; }
    for (const box of document.querySelectorAll("[data-gps-note]")) {
        const field = document.getElementById(box.dataset.gpsNote);
        const read = () => field.dttCodeMirror?.getValue() ?? field.value;
        const add = box.querySelector("[data-add]"), list = box.querySelector("[data-list]");
        const status = box.querySelector("small"), panel = box.querySelector("[data-points]");
        let token = 0;
        function draw() {
            if (panel.hidden) return;
            panel.replaceChildren();
            for (const [stamp, a, b] of points(read())) {
                const row = document.createElement("div");
                row.className = "border-top py-1";
                row.append(stamp + " · " + a + " " + b, document.createElement("br"));
                for (const [name,url] of [
                    ["Google Maps","https://www.google.com/maps/search/?api=1&query="+a+"%2C"+b],
                    ["OpenStreetMap","https://www.openstreetmap.org/?mlat="+a+"&mlon="+b+"#map=17/"+a+"/"+b],
                    ["Yandex","https://yandex.com/maps/?pt="+b+","+a+"&z=17"]]) {
                    const link = document.createElement("a");
                    link.href = url;
                    link.target = "_blank";
                    link.rel = "noopener noreferrer";
                    link.textContent = name;
                    row.append(link, " ");
                }
                panel.append(row);
            }
            if (!panel.childElementCount) panel.textContent = box.dataset.empty;
        }
        list.onclick = () => {
            panel.hidden = !panel.hidden;
            list.setAttribute("aria-expanded", String(!panel.hidden));
            draw();
        };
        const reset = () => {
            token++;
            panel.hidden = true;
            panel.replaceChildren();
            list.setAttribute("aria-expanded", "false");
            status.textContent = "";
            add.disabled = false;
        };
        field.addEventListener("gps-reset", reset);
        field.closest(".modal")?.addEventListener("hide.bs.modal", reset);
        field.addEventListener("input", draw);
        field.dttCodeMirror?.on("change", draw);
        add.onclick = () => {
            if (field.disabled || field.readOnly) return;
            if (!isSecureContext || !navigator.geolocation) { status.textContent = box.dataset.https; return; }
            const id = ++token;
            status.textContent = box.dataset.wait;
            add.disabled = true;
            const fail = () => {
                if (id === token) { status.textContent = box.dataset.error; add.disabled = false; }
            };
            navigator.geolocation.getCurrentPosition(pos => {
                if (token !== id) return;
                if (field.disabled || field.readOnly) return fail();
                const text = append(read(), new Date(), pos.coords.latitude, pos.coords.longitude) + "\n";
                const cm = field.dttCodeMirror;
                if (cm) cm.replaceRange(text.slice(cm.getValue().length), cm.posFromIndex(cm.getValue().length));
                field.value = text;
                if (cm) {
                    cm.focus();
                    cm.setCursor(cm.posFromIndex(text.length));
                } else {
                    field.focus();
                    field.setSelectionRange(text.length, text.length);
                    field.scrollTop = field.scrollHeight;
                }
                field.dispatchEvent(new Event("input", {bubbles:true}));
                status.textContent = " ±" + Math.round(pos.coords.accuracy) + " m";
                add.disabled = false;
            }, fail, {enableHighAccuracy:true, maximumAge:0, timeout:25000});
        };
    }
})();
