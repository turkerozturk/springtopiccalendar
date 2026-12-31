(() => {
    "use strict";
    const el = id => document.getElementById(id);
    const picker = el("trip-picker");
    if (!picker) return;
    const fold = s => s.toLowerCase().normalize("NFD").replace(/\p{M}/gu,"").replaceAll("ı","i");
    const options = Array.from(picker.options);
    el("trip-query").oninput = e => {
        const words = fold(e.target.value.trim()).split(/\s+/);
        const matches = options.filter(o => words.every(word => fold(o.text).includes(word)));
        const old = !e.target.value.trim() ? options.find(o => o.defaultSelected)?.value : picker.value;
        picker.replaceChildren(...matches);
        if (!matches.length) picker.add(new Option(picker.dataset.empty,""));
        else picker.value = matches.some(o => o.value===old) ? old : matches[0].value;
        picker.disabled = picker.form.querySelector("button").disabled = !matches.length;
    };
    picker.onchange = () => picker.form.requestSubmit();
    const photo = el("trip-photo");
    document.querySelectorAll(".photo-open").forEach(button => {
        button.onclick = () => {
            const image = button.querySelector("img");
            el("photo-name").textContent = image.alt;
            const full = photo.querySelector("img");
            full.alt = image.alt;
            full.src = image.src;
            photo.querySelector("a").href = button.closest("figure").querySelector(".trip-download").href;
            photo.showModal();
        };
    });
    photo.querySelector("button").onclick = () => photo.close();
    photo.onclose = () => photo.querySelector("img").removeAttribute("src");
    const clips = document.querySelectorAll(".trip-media audio");
    for (const audio of clips) audio.onplay = () => {
        for (const other of clips) if (audio !== other) other.pause();
    };

    const book = document.querySelector(".trip-scroll");
    const cards = Array.from(book.querySelectorAll(".trip-stop"));
    const points = cards.flatMap((card,index) => card.hasAttribute("data-lat")
        ? [{index, pos:[Number(card.dataset.lat), Number(card.dataset.lon)]}] : []);
    const box = el("route-map");
    let active = 0;
    let map, pins = [], programmedScroll = -1;
    function highlight(index, jump=false) {
        active = index;
        cards.forEach((card,i) => card.classList.toggle("active",i === index));
        el("trip-prev").disabled = index <= 0;
        el("trip-next").disabled = index >= cards.length-1;
        if (jump && cards[index]) {
            book.scrollTop += cards[index].getBoundingClientRect().top - book.getBoundingClientRect().top - 12;
            programmedScroll = book.scrollTop;
        }
        if (!map) return;
        for (const {marker,group} of pins) {
            const point = group.find(p => p.index === index);
            const node = marker.getElement();
            node.classList.toggle("current",!!point);
            node.querySelector("b").textContent = String((point ?? group[0]).index+1);
            marker.setZIndexOffset(point ? 1000 : 0);
            if (point) map.panInside(point.pos,{paddingTopLeft:[38,72],paddingBottomRight:[38,38],animate:false});
        }
    }
    cards.forEach((card,i) => {
        card.onclick = e => {
            if (e.target.closest("a, audio, .photo-open")) return;
            highlight(i);
        };
    });
    el("trip-prev").onclick = () => highlight(active-1,true);
    el("trip-next").onclick = () => highlight(active+1,true);
    let timer;
    book.addEventListener("scroll",() => {
        clearTimeout(timer);
        if (Math.abs(book.scrollTop-programmedScroll)<1) return;
        programmedScroll = -1;
        timer = setTimeout(() => {
            const at = book.getBoundingClientRect().top + Math.min(85,book.clientHeight/3);
            const visible = cards.findIndex(card => card.getBoundingClientRect().bottom > at);
            if (visible >= 0 && visible !== active) highlight(visible);
        },100);
    });
    highlight(active);
    if (!box || !points.length) return;
    if (!window.L) { el("map-info").textContent = el("map-info").dataset.error; return; }

    // No third-party requests until the user explicitly enables the tile layer.
    map = L.map(box,{maxZoom:19, zoomControl:true, attributionControl:false});
    const path = points.map(p => p.pos);
    const fit = () => map.fitBounds(path,{paddingTopLeft:[38,72],paddingBottomRight:[38,38],maxZoom:17,animate:false});
    fit();
    el("fit-route").onclick = fit;
    const line = L.polyline(path,{color:"#196e62",weight:4,opacity:.78,dashArray:"7 8",interactive:false});
    const route = el("connect-route");
    if (route) {
        route.onchange = () => route.checked ? line.addTo(map) : line.remove();
        route.onchange();
    }
    L.control.scale({imperial:false}).addTo(map);
    const copyright = L.control.attribution({prefix:false});
    const info = el("map-info"), tiles = el("map-tiles");
    const privacy = info.textContent;
    const layer = L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png",{
        maxZoom:19,referrerPolicy:"strict-origin-when-cross-origin",
        attribution:'&copy; <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noopener">OpenStreetMap</a>'
    });
    layer.on("tileerror",() => {
        if (map.hasLayer(layer)) { info.hidden = false; info.textContent = info.dataset.error; }
    });
    tiles.onclick = () => {
        const enable = !map.hasLayer(layer);
        if (enable) { copyright.addTo(map); layer.addTo(map); }
        else { layer.remove(); copyright.remove(); }
        tiles.setAttribute("aria-pressed",String(enable));
        tiles.textContent = enable ? tiles.dataset.off : tiles.dataset.on;
        info.textContent = privacy;
        info.hidden = enable;
    };
    // Identical and nearby fixes remain accessible even at the maximum zoom.
    function placePins() {
        pins.forEach(({marker}) => marker.remove());
        pins = [];
        const groups = [];
        for (const point of points) {
            const screen = map.latLngToLayerPoint(point.pos);
            const existing = groups.find(g => g.center.distanceTo(screen) < 36);
            if (existing) existing.group.push(point);
            else groups.push({center:screen,group:[point]});
        }
        for (const {group} of groups) {
            const first = group[0];
            const label = box.dataset.stop+" "+group.map(p => p.index+1).join(", ")+(group.length>1 ? " · "+box.dataset.group : "");
            const icon = L.divIcon({className:"trip-pin",iconSize:[36,36],iconAnchor:[18,18],
                html:"<b>"+(first.index+1)+"</b>"+(group.length>1 ? "<span>+"+(group.length-1)+"</span>" : "")});
            const marker = L.marker(first.pos,{icon, title:label, keyboard:true}).addTo(map);
            marker.getElement().setAttribute("aria-label",label);
            marker.on("click",() => {
                const current = group.findIndex(p => p.index === active);
                highlight(group[(current+1)%group.length].index,true);
            });
            pins.push({marker,group});
        }
        highlight(active);
    }
    map.on("zoomend",placePins);
    placePins();
    let previousWidth = box.clientWidth, previousHeight = box.clientHeight;
    new ResizeObserver(() => {
        if (box.clientWidth === previousWidth && box.clientHeight === previousHeight) return;
        previousWidth = box.clientWidth;
        previousHeight = box.clientHeight;
        map.invalidateSize({animate:false});
        fit();
    }).observe(box);
})();
