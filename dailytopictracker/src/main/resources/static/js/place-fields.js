(() => {
    const keys = ["latitude", "longitude"];
    const marker = text => text.split(/\r?\n/, 1)[0].trim().toLowerCase();
    function mark(text, kind) {
        const newline = text.includes("\r\n") ? "\r\n" : "\n";
        return "#" + kind + (text ? newline + newline + text : "");
    }

    function read(text) {
        if (marker(text) !== "#place") return null;
        const lines = text.split(/\r?\n/);
        const slots = {}, values = {};
        let duplicate = false;
        for (let i = 1; i < lines.length && lines[i].trim(); i++) {
            const match = lines[i].match(/^(\s*(latitude|longitude)(?:\s*[:=]\s*|\s+))(.*?)(\s*)$/i);
            if (!match) continue;
            const key = match[2].toLowerCase();
            if (slots[key]) duplicate = true;
            slots[key] = { index: i, prefix: match[1], suffix: match[4] };
            values[key] = match[3];
        }
        return { lines, slots, values, duplicate, newline: text.includes("\r\n") ? "\r\n" : "\n" };
    }

    function coordinate(raw, limit) {
        const text = raw.trim().replace(",", ".");
        if (text.length > 32 || !/^[+-]?(?:\d+(?:\.\d+)?|\.\d+)$/.test(text)) return null;
        const [whole, fraction] = text.replace(/^[+-]/, "").split(".");
        if (Number(whole) > limit || (Number(whole) === limit && /[1-9]/.test(fraction ?? ""))) return null;
        return text;
    }

    function point(lat, lng) {
        const a = coordinate(lat, 90), b = coordinate(lng, 180);
        return a == null || b == null ? null : [a, b];
    }

    function pasted(text) {
        const pair = text.trim().match(/^([+-]?\d+(?:[.,]\d+)?)\s*(?:[,;]|\s)\s*([+-]?\d+(?:[.,]\d+)?)$/);
        // A single decimal comma such as 41,0082 belongs to one field.
        if (!pair || /^[+-]?\d+,\d+$/.test(text.trim())) return null;
        return point(pair[1], pair[2]);
    }

    function apply(text, lat, lng) {
        const state = read(text);
        if (!state || state.duplicate) throw new Error("duplicate");
        const pair = point(lat, lng);
        if (!pair && (lat.trim() || lng.trim())) throw new Error("invalid");
        const extra = [];
        for (const [index, key] of keys.entries()) {
            const slot = state.slots[key];
            if (slot) {
                if (!pair) state.lines[slot.index] = null;
                else if (pair[index] !== state.values[key].replace(",", ".")) {
                    state.lines[slot.index] = slot.prefix + pair[index] + slot.suffix;
                }
            } else if (pair) extra.push(key + ": " + pair[index]);
        }
        state.lines.splice(1, 0, ...extra);
        return state.lines.filter(line => line !== null).join(state.newline);
    }

    if (typeof document === "undefined") { module.exports = { read, mark, point, pasted, apply }; return; }

    const field = document.getElementById("description");
    const contact = document.getElementById("contact-mark");
    const button = document.getElementById("place-fields-open");
    const dialog = document.getElementById("place-fields");
    const form = dialog.querySelector("form");
    const lat = form.elements.namedItem("latitude");
    const lng = form.elements.namedItem("longitude");
    const error = form.querySelector("[role=alert]");
    const mapBox = form.querySelector("[data-place-map]");
    const load = form.querySelector("[data-map-load]");
    const center = form.querySelector("[data-map-center]");
    const maps = form.querySelector("[data-maps]");
    const status = form.querySelector("[data-map-status]");
    const editor = field.dttCodeMirror;
    const current = () => editor?.getValue() ?? field.value;
    const refresh = () => {
        const first = marker(current());
        const typed = ["#food", "#place", "#contact"].includes(first);
        contact.hidden = typed;
        button.hidden = typed && first !== "#place";
        button.textContent = first === "#place" ? button.dataset.edit : "+ #place";
    };
    const replace = text => {
        const previous = current();
        if (previous === text) return;
        if (editor) editor.replaceRange(text, { line: 0, ch: 0 }, editor.posFromIndex(previous.length), "+context");
        field.value = text;
        field.dispatchEvent(new Event("input", { bubbles: true }));
    };
    field.addEventListener("input", refresh);
    editor?.on("change", refresh);
    refresh();
    contact.onclick = () => replace(mark(current(), "contact"));

    let original, source, map, pin;
    function preview() {
        const pair = point(lat.value, lng.value);
        if (error.textContent === dialog.dataset.invalid) error.textContent = "";
        maps.hidden = center.disabled = !pair;
        if (pair) maps.href = "https://www.google.com/maps/search/?api=1&query=" + encodeURIComponent(pair.join(","));
        else maps.removeAttribute("href");
        if (!map) return;
        if (pin) pin.remove();
        pin = pair ? L.circleMarker(pair.map(Number), {
            radius: 9, weight: 3, color: "#fff", fillColor: "#bd2925", fillOpacity: 1
        }).addTo(map) : null;
    }
    function fill([a, b]) {
        lat.value = a;
        lng.value = b;
        preview();
    }
    for (const input of [lat, lng]) {
        input.oninput = preview;
        input.onpaste = event => {
            const pair = pasted(event.clipboardData?.getData("text") ?? "");
            if (!pair) return;
            event.preventDefault();
            fill(pair);
        };
    }
    button.onclick = () => {
        original = current();
        source = marker(original) === "#place" ? original : mark(original, "place");
        const state = read(source);
        error.textContent = state.duplicate ? dialog.dataset.duplicate : "";
        status.textContent = "";
        load.hidden = false;
        mapBox.hidden = center.hidden = true;
        fill(keys.map(key => state.values[key] ?? ""));
        dialog.showModal();
        lat.select();
    };
    form.querySelector("[data-cancel]").onclick = () => dialog.close();
    form.querySelector("[data-map-clear]").onclick = () => fill(["", ""]);
    dialog.addEventListener("close", () => {
        map?.remove();
        pin = map = null;
    });
    center.onclick = () => {
        if (pin) map.setView(pin.getLatLng(), 16);
    };
    // No map services are contacted before this explicit action.
    load.onclick = () => {
        if (!window.L) { status.textContent = dialog.dataset.unavailable; return; }
        load.hidden = true;
        center.hidden = mapBox.hidden = false;
        const pair = point(lat.value, lng.value);
        map = L.map(mapBox).setView(pair ? pair.map(Number) : [30, 10], pair ? 16 : 2);
        L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
            maxZoom: 19,
            referrerPolicy: "strict-origin-when-cross-origin",
            attribution: '&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a> contributors'
        }).on("tileerror", () => { status.textContent = dialog.dataset.unavailable; }).addTo(map);
        map.on("click", e => {
            const p = e.latlng.wrap();
            fill([p.lat.toFixed(6), p.lng.toFixed(6)]);
        });
        preview();
    };
    form.onsubmit = event => {
        event.preventDefault();
        if (original !== current()) { error.textContent = dialog.dataset.changed; return; }
        let updated;
        try { updated = apply(source, lat.value, lng.value); }
        catch (e) {
            error.textContent = dialog.dataset[e.message];
            return;
        }
        replace(updated);
        dialog.close();
    };
})();
