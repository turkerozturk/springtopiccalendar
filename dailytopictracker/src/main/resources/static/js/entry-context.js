(() => {
    const fold = value => value.toLocaleLowerCase("tr").replaceAll("ı", "i")
        .normalize("NFD").replace(/\p{M}/gu, "").trim();

    function matches(rows, kind, query) {
        const words = fold(query).split(/\s+/);
        return rows.filter(row => {
            if (row.kind !== kind) return false;
            const label = fold(row.name + " " + row.category);
            return words.every(word => label.includes(word));
        });
    }

    // Only send additions and removals. Leave concurrent edits to unrelated topics untouched.
    function changes(original, selected) {
        const add = [...selected.values()].filter(row => !original.has(row.id))
            .map(({ id, kind, name, category }) => ({ id, kind, name, category }));
        const remove = [...original.keys()].filter(id => !selected.has(id));
        return add.length || remove.length ? { add, remove } : null;
    }

    function payload(delta) {
        if (!delta) return null;
        const ids = kind => delta.add.filter(row => row.kind === kind).map(row => row.id);
        return { addPlaces: ids("place"), addContacts: ids("contact"), removeContext: delta.remove };
    }

    if (typeof document === "undefined") { module.exports = { matches, changes, payload }; return; }

    const element = (tag, classes, text) => {
        const node = document.createElement(tag);
        node.className = classes;
        if (text != null) node.textContent = text;
        return node;
    };

    function picker(root) {
        const labels = root.dataset;
        const buttons = [...root.querySelectorAll("button[data-kind]")];
        const panel = root.querySelector("#context-options");
        const input = panel.querySelector("input");
        const results = panel.querySelector("[data-context-results]");
        const status = panel.querySelector("[role=status]");
        const chips = root.querySelector("[data-context-selected]");
        const fields = root.querySelector("[data-context-fields]");
        let saved, selected, kind, catalog, request;
        const snapshot = () => changes(saved, selected);

        function redraw() {
            chips.replaceChildren();
            fields.replaceChildren();
            const delta = payload(snapshot());
            for (const [name, ids] of Object.entries(delta || {})) {
                for (const id of ids) {
                    const field = document.createElement("input");
                    Object.assign(field, { type: "hidden", name, value: id });
                    fields.append(field);
                }
            }
            const counts = new Map();
            for (const { name } of selected.values()) counts.set(name, (counts.get(name) ?? 0) + 1);
            for (const row of selected.values()) {
                const place = row.kind === "place";
                const chip = element("span", "d-inline-flex align-items-center gap-2 border rounded px-2 mt-1 mw-100 "
                    + (place ? "bg-primary-subtle" : "bg-success-subtle"));
                const icon = element("i", place ? "fa-solid fa-location-dot" : "fa-solid fa-user");
                icon.setAttribute("aria-hidden", "true");
                const name = element("a", "text-break text-body", row.name);
                if (counts.get(row.name) > 1) name.textContent += " · #" + row.id;
                name.href = labels.topics + "/" + Number(row.id);
                name.target = "_blank";
                name.rel = "noopener";
                name.title = row.category + " · #" + row.id;
                name.setAttribute("aria-label", "#" + row.kind + " · " + row.name + " · " + row.category);
                chip.append(icon, name);
                if (row.mapsUrl) {
                    const map = element("a", "small", labels.map);
                    Object.assign(map, { href: row.mapsUrl, target: "_blank", rel: "noopener noreferrer" });
                    chip.append(map);
                }
                const remove = element("button", "btn btn-sm btn-link text-body px-1 py-0 fs-5 text-decoration-none", "×");
                remove.type = "button";
                remove.setAttribute("aria-label", labels.remove + " · " + row.name);
                remove.onclick = event => {
                    // The button disappears on redraw. HTMX's parent form handler expects a connected button.
                    event.stopPropagation();
                    change(row, false);
                    if (panel.hidden) buttons.find(button => button.dataset.kind === row.kind).focus();
                    else input.focus();
                };
                chip.append(remove);
                chips.append(chip);
            }
            for (const box of results.querySelectorAll("input")) box.checked = selected.has(Number(box.value));
        }

        function change(row, checked) {
            if (checked) selected.set(row.id, saved.get(row.id) ?? row);
            else selected.delete(row.id);
            redraw();
            root.dispatchEvent(new Event("change", { bubbles: true }));
        }

        function filter() {
            results.replaceChildren();
            if (!catalog) return;
            const found = matches(catalog, kind, input.value);
            status.textContent = found.length ? "#" + kind + " · " + found.length
                : (catalog.some(row => row.kind === kind) ? labels.none : labels.empty + " #" + kind);
            let offset = 0;
            function more() {
                for (const row of found.slice(offset, offset + 30)) {
                    const label = element("label", "list-group-item list-group-item-action d-flex align-items-center gap-2 py-2");
                    const box = element("input", "form-check-input flex-shrink-0 mt-0");
                    Object.assign(box, { type: "checkbox", checked: selected.has(row.id), value: row.id });
                    box.onchange = () => change(row, box.checked);
                    const text = element("span", "text-break", row.name);
                    text.append(element("small", "d-block text-body-secondary", row.category + " · #" + row.id));
                    label.append(box, text);
                    results.append(label);
                }
                offset += 30;
                if (offset < found.length) {
                    const button = element("button", "btn btn-sm btn-outline-secondary", labels.more);
                    button.type = "button";
                    button.onclick = event => {
                        event.stopPropagation();
                        button.remove();
                        more();
                    };
                    results.append(button);
                }
            }
            more();
            results.scrollTop = 0;
        }

        function close(focus = false) {
            const current = buttons.find(button => button.dataset.kind === kind);
            panel.hidden = true;
            kind = null;
            for (const button of buttons) {
                button.setAttribute("aria-expanded", "false");
                button.classList.remove("active");
            }
            if (current) root.dispatchEvent(new Event("context-layout"));
            if (focus) current?.focus();
        }

        function open(button) {
            if (kind === button.dataset.kind) return close();
            kind = button.dataset.kind;
            for (const other of buttons) {
                other.setAttribute("aria-expanded", String(other === button));
                other.classList.toggle("active", other === button);
            }
            for (const link of panel.querySelectorAll("[data-create]")) link.hidden = link.dataset.create !== kind;
            panel.hidden = false;
            root.dispatchEvent(new Event("context-layout"));
            input.value = "";
            input.focus();
            if (catalog) filter();
            else load();
        }

        async function load() {
            if (request) return;
            catalog = null;
            results.replaceChildren();
            status.textContent = labels.loading;
            const pending = request = new AbortController();
            try {
                const response = await fetch(labels.url, { cache: "no-store", signal: pending.signal });
                if (!response.ok) throw new Error();
                const data = await response.json();
                if (!Array.isArray(data)) throw new Error();
                if (request !== pending) return;
                const collator = new Intl.Collator(labels.language || undefined, { sensitivity: "base", numeric: true });
                catalog = data.sort((a, b) => collator.compare(a.name, b.name) || a.id - b.id);
                if (kind) filter();
            } catch {
                if (request === pending) status.textContent = labels.error;
            } finally {
                if (request === pending) request = null;
            }
        }

        function restore(delta) {
            selected = new Map(saved);
            if (delta) {
                for (const id of delta.remove) selected.delete(id);
                for (const { id, name, kind, category } of delta.add) {
                    if (!saved.has(id)) selected.set(id, { id, name, kind, category });
                }
            }
            redraw();
        }

        function reset(links = []) {
            request?.abort();
            request = catalog = null;
            close();
            results.replaceChildren();
            saved = new Map(links.map(row => [row.id, row]));
            restore(null);
        }

        const read = selector => [...chips.querySelectorAll(selector)].map(node => ({
            ...node.dataset, name: node.textContent, id: Number(node.dataset.id)
        }));
        const pending = { add: read("[data-pending]"), remove: [...chips.querySelectorAll("[data-removed]")]
            .map(el => Number(el.dataset.removed)) };
        reset(read("[data-saved]"));
        restore(pending);
        for (const button of buttons) button.onclick = () => open(button);
        panel.querySelector(".btn-close").onclick = () => close(true);
        panel.querySelector("[data-context-refresh]").onclick = load;
        input.oninput = filter;
        input.onkeydown = event => {
            if (event.key === "Enter") {
                event.preventDefault();
                results.querySelector("input")?.focus();
            }
        };
        root.onkeydown = event => {
            if (event.key === "Escape" && !panel.hidden) {
                event.preventDefault();
                event.stopPropagation();
                close(true);
            }
        };
        return { reset, restore, snapshot, payload: () => payload(snapshot()) };
    }

    for (const root of document.querySelectorAll("[data-context-picker]")) root.contextPicker = picker(root);
})();
