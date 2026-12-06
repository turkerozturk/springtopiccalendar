document.querySelectorAll("[data-entity-icon-picker]").forEach(picker => {
    if (picker.dataset.iconPickerReady) return;
    picker.dataset.iconPickerReady = "true";
    const search = picker.querySelector("[data-icon-search]");
    const set = picker.querySelector("[data-icon-set]");
    const choices = picker.querySelector("[data-icon-choices]");
    const preview = picker.querySelector("[data-icon-preview]");
    const label = picker.querySelector("[data-icon-label]");
    const value = picker.querySelector("[data-icon-value]");
    const status = picker.querySelector("[data-icon-status]");
    const attributions = picker.querySelectorAll("[data-icon-attribution]");
    const previous = picker.querySelector("[data-icon-prev]");
    const next = picker.querySelector("[data-icon-next]");
    let page = 0;
    let timer;
    let pending;

    function select(key, name) {
        value.value = key;
        updateAttribution();
        const glyph = window.dttEntityIcon(key, picker.dataset.iconImage);
        preview.replaceChildren(...(glyph ? [glyph] : []));
        preview.hidden = !glyph;
        label.textContent = name;
        choices.querySelectorAll("button").forEach(button => {
            button.setAttribute("aria-pressed", String(button.dataset.key === key));
        });
    }

    function updateAttribution() {
        for (const attribution of attributions) {
            const prefix = attribution.dataset.iconAttribution;
            attribution.hidden = !value.value.startsWith(prefix) && !choices.querySelector('[data-key^="' + prefix + '"]');
        }
    }

    function load(delay = 0) {
        clearTimeout(timer);
        pending?.abort();
        choices.replaceChildren();
        updateAttribution();
        previous.hidden = true;
        next.hidden = true;
        if (!picker.open) return;
        status.textContent = "Loading icons…";
        const request = new AbortController();
        pending = request;
        timer = setTimeout(async () => {
            try {
                const params = new URLSearchParams({ q: search.value.trim(), set: set.value, page });
                const response = await fetch(picker.dataset.iconCatalog + "?" + params, { signal: request.signal });
                if (!response.ok || response.redirected) throw new Error();
                const data = await response.json();
                if (request.signal.aborted) return;

                status.textContent = data.items.length ? "Page " + (page + 1) : "No matching icons.";
                const options = new Map([...set.options].map(option => [option.value, option.text]));
                for (const icon of data.items) {
                    const button = document.createElement("button");
                    button.type = "button";
                    button.dataset.key = icon.key;
                    button.title = icon.label + " · " + options.get(icon.set);
                    button.setAttribute("aria-label", button.title);
                    button.setAttribute("aria-pressed", String(value.value === icon.key));
                    button.append(window.dttEntityIcon(icon.key, picker.dataset.iconImage));
                    button.addEventListener("click", () => select(icon.key, icon.label));
                    choices.append(button);
                }
                updateAttribution();
                choices.scrollTop = 0;
                previous.hidden = page === 0;
                next.hidden = !data.hasNext;
            } catch {
                if (!request.signal.aborted) status.textContent = "Could not load icons. Reopen the picker to try again.";
            }
        }, delay);
    }

    search.addEventListener("input", () => { page = 0; load(180); });
    search.addEventListener("keydown", event => { if (event.key === "Enter") event.preventDefault(); });
    set.addEventListener("change", () => { page = 0; load(); });
    previous.addEventListener("click", () => { page--; load(); });
    next.addEventListener("click", () => { page++; load(); });
    value.addEventListener("change", () => select(value.value, value.value || "No icon"));
    picker.querySelector("[data-icon-clear]").addEventListener("click", () => select("", "No icon"));
    picker.addEventListener("toggle", () => load());
    updateAttribution();
    if (picker.open) load();
});
