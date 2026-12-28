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
            const match = lines[i].match(/^(\s*(latitude|longitude|radius)(?:\s*[:=]\s*|\s+))(.*?)(\s*)$/i);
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

    // Read only the supplied text. Never fetch a shared link or follow a redirect.
    function locate(raw) {
        const text = raw.trim();
        if (!text || text.length > 8192) return null;
        function result(pair, center = false) { return pair ? { pair, center } : null; }
        function pair(value, reverse = false) {
            const m = value?.trim().match(/^([+-]?\d+(?:\.\d+)?)\s*[,~]\s*([+-]?\d+(?:\.\d+)?)$/);
            return m && (reverse ? point(m[2], m[1]) : point(m[1], m[2]));
        }
        const plain = pasted(text) ?? pair(text);
        if (plain) return result(plain);
        const fields = read("#place\n" + text);
        if (!fields.duplicate && fields.values.latitude && fields.values.longitude)
            return result(point(fields.values.latitude, fields.values.longitude));

        let url;
        try {
            url = new URL(text.replace(/^www\./i, "https://www."));
        } catch { return null; }
        const params = url.searchParams;
        if (url.protocol === "geo:") return result(pair(params.get("q")) ?? pair(url.pathname.split(";")[0]));
        if (!["http:", "https:"].includes(url.protocol)) return null;
        const host = url.hostname;
        for (const [a,b] of [["mlat","mlon"],["lat","lon"],["lat","lng"],["latitude","longitude"]]) {
            if (params.has(a) || (a === "mlat" && params.has(b))) {
                if (a === "lat" && !params.has(b) && params.has("lng")) continue;
                return result(point(params.get(a) ?? "", params.get(b) ?? ""));
            }
        }
        let path, hash;
        try {
            path = decodeURIComponent(url.pathname);
            hash = decodeURIComponent(url.hash);
        } catch { return null; }
        const osm = hash.match(/^#map=\d+(?:\.\d+)?\/([^/]+)\/([^/&?]+)(?:[&?/]|$)/i);
        if (osm) return result(point(osm[1], osm[2]), true);
        if (/(^|\.)yandex\.(ru|com|com\.tr|kz|by|uz)$/i.test(host) || host === "yandex.eu") {
            if (params.has("pt")) return result(pair(params.get("pt").split(",").slice(0,2).join(","), true));
            if (params.has("whatshere[point]")) return result(pair(params.get("whatshere[point]"), true));
            return result(pair(params.get("ll"), true), true);
        }
        // Google place URLs can include a pin and a different viewport. Prefer the pin.
        const pin = [...path.matchAll(/!3d([+-]?\d+(?:\.\d+)?)!4d([+-]?\d+(?:\.\d+)?)(?=!|\/|$)/g)].pop();
        if (pin) return result(point(pin[1], pin[2]));
        for (const key of ["destination","daddr","query","q","coordinate","ll","center","cp"]) {
            const coords = pair(params.get(key));
            if (coords) return result(coords, ["center","cp"].includes(key));
        }
        const place = path.match(/\/(?:search|place)\/([^/]+)(?:\/|$)/);
        if (place && pair(place[1])) return result(pair(place[1]));
        const view = path.match(/\/@([^,]+),([^,/]+)(?:[,/]|$)/);
        return view ? result(point(view[1], view[2]), true) : null;
    }

    function apply(text, lat, lng, radius) {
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
        if (radius !== undefined) {
            const slot = state.slots.radius;
            if (radius && (!/^\d{1,5}$/.test(radius) || Number(radius) < 10 || Number(radius) > 50000))
                throw new Error("invalid");
            if (slot) state.lines[slot.index] = radius ? slot.prefix + radius + slot.suffix : null;
            else if (radius) extra.push("radius: " + radius);
        }
        state.lines.splice(1, 0, ...extra);
        return state.lines.filter(line => line !== null).join(state.newline);
    }

    if (typeof document === "undefined") { module.exports = { read, mark, point, pasted, locate, apply }; return; }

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

    let original, source, map, pin, circle;
    const radius = form.elements.namedItem("radius");
    radius.oninput = preview;
    function preview() {
        const pair = point(lat.value, lng.value);
        if (error.textContent === dialog.dataset.invalid) error.textContent = "";
        maps.hidden = center.disabled = !pair;
        if (pair) maps.href = "https://www.google.com/maps/search/?api=1&query=" + encodeURIComponent(pair.join(","));
        else maps.removeAttribute("href");
        if (!map) return;
        if (pin) pin.remove();
        circle?.remove();
        circle = pair && radius.validity.valid ? L.circle(pair.map(Number), {
            radius: Number(radius.value || 100), weight: 2, fillOpacity: 0.12
        }).addTo(map) : null;
        pin = pair ? L.circleMarker(pair.map(Number), {
            radius: 9, weight: 3, color: "#fff", fillColor: "#bd2925", fillOpacity: 1
        }).addTo(map) : null;
    }
    function fill([a, b]) {
        lat.value = a;
        lng.value = b;
        preview();
    }
    const sourceInput = form.querySelector("#place-source");
    const parsing = form.querySelector("[data-parse-status]");
    function parseSource() {
        const match = locate(sourceInput.value);
        parsing.classList.toggle("text-danger", !match);
        parsing.textContent = !match ? parsing.dataset.failed
            : match.center ? parsing.dataset.center : parsing.dataset.found;
        if (!match) return;
        fill(match.pair);
        if (map && pin) map.setView(pin.getLatLng(), Math.max(map.getZoom(), 15));
    }
    function clearSource() {
        parsing.classList.remove("text-danger");
        parsing.textContent = parsing.dataset.help;
    }
    form.querySelector("[data-parse]").onclick = parseSource;
    sourceInput.onkeydown = event => {
        if (event.key === "Enter") { event.preventDefault(); parseSource(); }
    };
    sourceInput.oninput = event => {
        clearSource();
        if (event.inputType === "insertFromPaste") parseSource();
    };
    for (const input of [lat, lng]) {
        input.oninput = preview;
        input.onpaste = event => {
            const text = event.clipboardData?.getData("text") ?? "";
            if (/^(?:https?:\/\/|www\.|geo:)/i.test(text.trim())) {
                event.preventDefault();
                sourceInput.value = text.trim();
                parseSource();
                return;
            }
            const pair = pasted(text);
            if (!pair) return;
            event.preventDefault();
            fill(pair);
        };
    }
    button.onclick = () => {
        sourceInput.value = "";
        clearSource();
        original = current();
        source = marker(original) === "#place" ? original : mark(original, "place");
        const state = read(source);
        error.textContent = state.duplicate ? dialog.dataset.duplicate : "";
        status.textContent = "";
        load.hidden = false;
        mapBox.hidden = center.hidden = true;
        radius.value = state.values.radius ?? "";
        fill(keys.map(key => state.values[key] ?? ""));
        dialog.showModal();
        lat.select();
    };
    form.querySelector("[data-cancel]").onclick = () => dialog.close();
    form.querySelector("[data-map-clear]").onclick = () => fill(["", ""]);
    dialog.addEventListener("close", () => {
        map?.remove();
        circle = pin = map = null;
    });
    center.onclick = () => {
        if (circle) map.fitBounds(circle.getBounds(), {padding:[12,12], maxZoom:18});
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
        if (circle) center.onclick();
    };
    form.onsubmit = event => {
        event.preventDefault();
        if (original !== current()) { error.textContent = dialog.dataset.changed; return; }
        let updated;
        try { updated = apply(source, lat.value, lng.value, radius.value); }
        catch (e) {
            error.textContent = dialog.dataset[e.message];
            return;
        }
        replace(updated);
        dialog.close();
    };
})();
