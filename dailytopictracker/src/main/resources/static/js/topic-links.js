(() => {
    // A prefix tree of whole words, spaces and punctuation keeps lookup independent of catalog size.
    const pieces = /[\p{L}\p{M}\p{N}_]+|\s+|[^\s]/gu;
    const upper = /^[\p{Lu}\p{Lt}]/u;
    const token = value => /^\s/u.test(value) ? " " : value.normalize("NFC").toLocaleLowerCase("tr");

    function indexTopics(rows) {
        const root = new Map();
        for (const row of rows) {
            const name = row.name.trim();
            if (!name) continue;
            let branch = root;
            for (const part of name.match(pieces)) {
                const key = token(part);
                if (!branch.has(key)) branch.set(key, new Map());
                branch = branch.get(key);
            }
            (branch.targets ??= []).push(row);
        }
        return root;
    }

    function matches(text, index) {
        const found = [];
        // Also protect URLs, e-mail and literal Markdown shown in plain-text history/preview rows.
        const protectedText = /(?:[a-z][a-z0-9+.-]*:\/\/|www\.)[^\s<>]+|(?<!\S)[^\s@]+@[^\s@]+|`{3}[\s\S]*?(?:`{3}|$)|`[^`\n]*`|!?\[[^\]\n]*\]\([^)\n]*\)/giu;
        let offset = 0;
        function scan(end) {
            const parts = [...text.slice(offset, end).matchAll(pieces)];
            for (let i = 0; i < parts.length; i++) {
                if (!upper.test(parts[i][0])) continue;
                let branch = index;
                let best;
                for (let k = i; k < parts.length; k++) {
                    branch = branch.get(token(parts[k][0]));
                    if (!branch) break;
                    if (branch.targets) best = { last: k, targets: branch.targets };
                }
                if (!best) continue;
                const last = parts[best.last];
                found.push({ start: offset + parts[i].index, end: offset + last.index + last[0].length,
                    targets: best.targets });
                i = best.last;
            }
        }
        for (const skip of text.matchAll(protectedText)) {
            scan(skip.index);
            offset = skip.index + skip[0].length;
        }
        scan(text.length);
        return found;
    }

    if (typeof document === "undefined") {
        module.exports = { indexTopics, matches };
        return;
    }
    const config = document.currentScript.dataset;
    const key = "dtt.topic-links:" + config.topics;
    const toggle = "[data-topic-links-toggle]";
    const viewer = "[data-topic-text]";
    let enabled = true;
    try { enabled = localStorage.getItem(key) !== "off"; } catch { /* Session only. */ }
    let catalog;

    function link(topic, text) {
        const a = document.createElement("a");
        a.href = config.topics + "/" + encodeURIComponent(topic.id);
        a.target = "_blank";
        a.rel = "noopener";
        a.title = topic.category + " · " + topic.name;
        a.textContent = text;
        return a;
    }

    function choose(button, topics) {
        const dialog = document.createElement("dialog");
        dialog.className = "rounded border p-3 shadow";
        dialog.setAttribute("aria-label", config.choose);
        const header = document.createElement("div");
        header.className = "d-flex align-items-center justify-content-between gap-3 mb-2";
        header.textContent = config.choose;
        const close = document.createElement("button");
        close.type = "button";
        close.className = "btn-close";
        close.setAttribute("aria-label", "Close");
        close.onclick = () => dialog.close();
        header.append(close);
        dialog.append(header);
        for (const topic of topics) {
            const item = link(topic, topic.category + " / " + topic.name + " (#" + topic.id + ")");
            item.className = "d-block py-1";
            item.onclick = () => dialog.close();
            dialog.append(item);
        }
        (button.closest(".modal") ?? document.body).append(dialog);
        dialog.addEventListener("close", () => dialog.remove(), { once: true });
        dialog.showModal();
    }

    function decorate(root, index) {
        const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
        const nodes = [];
        while (walker.nextNode()) {
            const node = walker.currentNode;
            if (!node.parentElement.closest("a,button,code,pre,kbd,samp,script,style,textarea,[contenteditable]")) nodes.push(node);
        }
        for (const node of nodes) {
            const text = node.data;
            const hits = matches(text, index);
            if (!hits.length) continue;
            const result = document.createDocumentFragment();
            let cursor = 0;
            for (const hit of hits) {
                result.append(text.slice(cursor, hit.start));
                const label = text.slice(hit.start, hit.end);
                const item = hit.targets.length === 1 ? link(hit.targets[0], label) : document.createElement("button");
                if (hit.targets.length > 1) {
                    item.type = "button";
                    item.className = "btn btn-link p-0 align-baseline border-0";
                    item.style.font = "inherit";
                    item.textContent = label;
                    item.title = config.choose;
                    item.setAttribute("aria-haspopup", "dialog");
                    item.onclick = () => choose(item, hit.targets);
                }
                item.dataset.autoTopic = "";
                item.style.textDecoration = "underline";
                result.append(item);
                cursor = hit.end;
            }
            result.append(text.slice(cursor));
            node.replaceWith(result);
        }
    }

    function renderButton(button) {
        button.dataset.hint ??= button.title;
        button.hidden = false;
        button.classList.toggle("active", enabled);
        button.setAttribute("aria-pressed", String(enabled));
    }

    function scan(scope) {
        const select = selector => scope.matches?.(selector) ? [scope] : [...scope.querySelectorAll(selector)];
        select(toggle).forEach(renderButton);
        if (!enabled) return;
        const roots = select(viewer).filter(root => root.textContent.trim());
        if (!roots.length) return;
        catalog ??= fetch(config.topics + "/link-targets", { cache: "no-store", redirect: "error" })
            .then(response => {
                if (!response.ok) throw new Error();
                return response.json();
            }).then(indexTopics);
        const request = catalog;
        request.then(index => {
            if (request !== catalog || !enabled) return;
            for (const root of roots) if (root.isConnected) decorate(root, index);
        }).catch(() => {
            if (request !== catalog) return;
            catalog = null;
            document.querySelectorAll(toggle).forEach(btn => {
                btn.title = config.failed;
                btn.classList.add("text-danger");
            });
        });
    }

    function apply(value) {
        enabled = value;
        catalog = null;
        for (const auto of document.querySelectorAll("[data-auto-topic]")) {
            const parent = auto.parentNode;
            auto.replaceWith(document.createTextNode(auto.textContent));
            parent.normalize();
        }
        document.querySelectorAll(toggle).forEach(btn => {
            btn.classList.remove("text-danger");
            btn.title = btn.dataset.hint;
        });
        scan(document);
    }

    document.addEventListener("click", event => {
        if (!event.target.closest(toggle)) return;
        apply(!enabled);
        try { localStorage.setItem(key, enabled ? "on" : "off"); } catch { /* Session only. */ }
    });
    window.addEventListener("storage", event => {
        if (event.key === key) apply(event.newValue !== "off");
    });
    // Covers HTMX, the entry viewer, the tracker day summary, and the topic tree.
    new MutationObserver(changes => {
        for (const change of changes) for (const node of change.addedNodes) {
            if (node.nodeType === Node.ELEMENT_NODE && !node.hasAttribute("data-auto-topic")
                && (node.matches(toggle + "," + viewer) || node.querySelector(toggle + "," + viewer))) scan(node);
        }
    }).observe(document.body, { childList: true, subtree: true });
    scan(document);
})();
