(() => {
    const page = document.getElementById("entry-network");
    const filter = document.getElementById("entry-network-filter");
    const canvas = document.getElementById("entry-network-map");
    const topicInfo = document.getElementById("entry-network-topic-info");
    const pairs = document.getElementById("entry-network-pairs");
    const status = document.getElementById("entry-network-status");
    const details = document.getElementById("entry-network-events");
    const selection = document.getElementById("entry-network-selection");
    const context = canvas.getContext("2d");
    const params = new URLSearchParams([...new FormData(filter)].filter(([, value]) => value));
    const focus = Number(params.get("topicId"));
    let edges = [];
    let nodes = new Map();
    let points = new Map();
    let selected;
    let activeRequest;

    function element(tag, text, css) {
        const node = document.createElement(tag);
        if (text !== undefined) node.textContent = text;
        if (css) node.className = css;
        return node;
    }

    function link(label, href) {
        const node = element("a", label);
        node.href = href;
        return node;
    }

    function focusUrl(id) {
        const next = new URLSearchParams(params);
        next.set("topicId", id);
        return page.dataset.networkUrl + "?" + next;
    }

    function draw() {
        if (!context) return;
        const width = canvas.clientWidth;
        const height = canvas.clientHeight;
        if (!width || !height) return;
        const ratio = window.devicePixelRatio || 1;
        canvas.width = Math.round(width * ratio);
        canvas.height = Math.round(height * ratio);
        context.setTransform(ratio, 0, 0, ratio, 0, 0);
        const radius = Math.min(width, height) / 2 - 22;
        const satellites = [...nodes.values()].filter(node => node.id !== focus);
        points = new Map(satellites.map((node, index) => {
            const angle = 2 * Math.PI * index / satellites.length - Math.PI / 2;
            return [node.id, {
                x: width / 2 + radius * Math.cos(angle),
                y: height / 2 + radius * Math.sin(angle)
            }];
        }));
        if (nodes.has(focus)) points.set(focus, { x: width / 2, y: height / 2 });

        for (const edge of edges) {
            const a = points.get(edge.firstId);
            const b = points.get(edge.secondId);
            context.beginPath();
            context.moveTo(a.x, a.y);
            context.lineTo(b.x, b.y);
            context.strokeStyle = edge === selected ? "#0751b6" : "#a3b4c6";
            context.lineWidth = Math.min(8, 1 + Math.log2(edge.events + 1)) + (edge === selected ? 1 : 0);
            context.stroke();
        }

        context.font = "12px system-ui";
        context.textAlign = "center";
        for (const node of nodes.values()) {
            const p = points.get(node.id);
            const highlighted = node.id === focus || node.id === selected?.firstId || node.id === selected?.secondId;
            const size = highlighted ? 8 : 5;
            context.beginPath();
            context.arc(p.x, p.y, size, 0, 2 * Math.PI);
            context.fillStyle = highlighted ? "#0751b6" : "#25496d";
            context.fill();
            if (nodes.size > 20 && !highlighted) continue;
            const label = node.name.length > 20 ? node.name.slice(0, 19) + "…" : node.name;
            const halfLabel = context.measureText(label).width / 2 + 2;
            const x = Math.min(width - halfLabel, Math.max(halfLabel, p.x));
            context.fillStyle = "#172c41";
            context.fillText(label, x, p.y + size + 13);
        }
    }

    async function getJson(url, query, signal) {
        const response = await fetch(url + "?" + query, { signal, cache: "no-store" });
        if (!response.ok || response.redirected) throw new Error("Network request failed");
        return response.json();
    }

    async function selectEdge(edge) {
        selected = edge;
        draw();
        for (const button of pairs.querySelectorAll("button")) {
            const active = edges[Number(button.dataset.index)] === edge;
            button.classList.toggle("active", active);
            button.setAttribute("aria-pressed", String(active));
        }
        selection.textContent = edge.firstName + " · " + edge.secondName;
        details.textContent = "Loading events…";
        activeRequest?.abort();
        const request = new AbortController();
        activeRequest = request;
        const query = new URLSearchParams(params);
        query.set("first", edge.firstId);
        query.set("second", edge.secondId);
        try {
            const data = await getJson(page.dataset.eventsUrl, query, request.signal);
            if (request.signal.aborted) return;
            details.replaceChildren();
            const focusLinks = element("p", undefined, "small");
            focusLinks.append(link("Focus " + edge.firstName, focusUrl(edge.firstId)), " · ",
                link("Focus " + edge.secondName, focusUrl(edge.secondId)));
            details.append(focusLinks);
            const list = element("ul", undefined, "list-unstyled mb-0");
            for (const event of data.events) {
                const item = element("li", undefined, "border-top pt-2 mb-2");
                item.append(element("strong", event.date), event.source === "manual" ? " · Manual link" : " · Event " + event.id);
                const members = element("ul", undefined, "small");
                for (const member of event.members) {
                    const row = element("li");
                    row.append(link(member.name, page.dataset.topicUrl + member.topicId), " · ",
                        link(member.date || "Entry", page.dataset.entryUrl + member.entryId + "?returnPage=entries&topicId=" + member.topicId));
                    const split = element("button", "Split entry", "btn btn-sm btn-outline-secondary ms-2");
                    split.type = "button";
                    split.dataset.splitEntry = member.entryId;
                    split.setAttribute("aria-haspopup", "dialog");
                    row.append(split);
                    members.append(row);
                }
                item.append(members);
                list.append(item);
            }
            details.append(list);
            if (data.truncated) details.append(element("p", "Showing the 100 most recent events.", "small mb-0"));
        } catch {
            if (!request.signal.aborted) details.textContent = "Could not load the events. Select the connection to retry.";
        }
    }

    function distanceToEdge(x, y, a, b) {
        const dx = b.x - a.x;
        const dy = b.y - a.y;
        const length = dx * dx + dy * dy;
        if (!length) return Math.hypot(x - a.x, y - a.y);
        const k = Math.max(0, Math.min(1, ((x - a.x) * dx + (y - a.y) * dy) / length));
        return Math.hypot(x - a.x - k * dx, y - a.y - k * dy);
    }

    canvas.addEventListener("click", event => {
        const box = canvas.getBoundingClientRect();
        const x = event.clientX - box.left;
        const y = event.clientY - box.top;
        for (const [id, point] of points) {
            if (Math.hypot(point.x - x, point.y - y) <= 11) {
                location.href = id === focus ? topicInfo.href : focusUrl(id);
                return;
            }
        }
        let closest;
        let best = 9;
        for (const edge of edges) {
            const distance = distanceToEdge(x, y, points.get(edge.firstId), points.get(edge.secondId));
            if (distance < best) {
                best = distance;
                closest = edge;
            }
        }
        if (closest) selectEdge(closest);
    });

    async function load() {
        try {
            const data = await getJson(page.dataset.dataUrl, params);
            const previous = selected;
            pairs.replaceChildren();
            edges = data.edges;
            nodes = new Map();
            edges.forEach((edge, index) => {
                nodes.set(edge.firstId, { id: edge.firstId, name: edge.firstName });
                nodes.set(edge.secondId, { id: edge.secondId, name: edge.secondName });
                const button = element("button", edge.firstName + " · " + edge.secondName + " (" + edge.events + ")",
                    "list-group-item list-group-item-action text-break");
                button.type = "button";
                button.dataset.index = index;
                button.setAttribute("aria-pressed", "false");
                button.addEventListener("click", () => selectEdge(edge));
                pairs.append(button);
            });
            status.textContent = !edges.length ? "No shared events in this view."
                : data.truncated ? "Showing the 80 strongest connections. Select a topic or narrow the dates to explore further."
                    : `${edges.length} connections`;
            const active = previous && edges.find(e => e.firstId === previous.firstId && e.secondId === previous.secondId);
            if (active) selectEdge(active);
            else draw();
        } catch {
            status.textContent = "Could not load the network. Reload to retry.";
        }
    }

    if ("ResizeObserver" in window) new ResizeObserver(draw).observe(canvas);
    else window.addEventListener("resize", draw);
    document.addEventListener("entry-split-saved", load);
    load();
})();
