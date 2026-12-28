(() => {
    const nutrients = ["kcal", "fat", "carbohydrate", "protein", "fiber", "sodium", "fat_saturated", "sugar"];
    const keys = [...nutrients, "default", "price", "price-date", "barcode"];
    const numeric = /^(?:\d+(?:[.,]\d*)?|[.,]\d+)$/;
    const marked = text => /^#food[ \t]*(?:\r?\n|$)/i.test(text);

    function valid(key, value) {
        if (key === "barcode") return /^[A-Za-z0-9._+/-]{1,128}$/.test(value);
        if (key !== "price-date") return numeric.test(value) && Number.isFinite(Number(value.replace(",", ".")));
        if (value === "0000-00-00") return true;
        const date = new Date(value + "T00:00:00Z");
        return /^\d{4}-\d{2}-\d{2}$/.test(value) && Number.isFinite(date.valueOf()) &&
            date.toISOString().slice(0, 10) === value;
    }

    // Match the parser's positional fallback and last labelled value before the first blank line.
    function read(text) {
        if (!marked(text)) return null;
        const lines = text.split(/\r?\n/);
        const values = {}, slots = {};
        let end = 1;
        while (end < lines.length && lines[end].trim()) {
            const line = lines[end];
            const field = line.match(/^(\s*([\w-]+)[:=\s]+)(.*?)(\s*)$/);
            const raw = field?.[2].toLowerCase();
            const key = raw === "fat-saturated" ? "fat_saturated" : raw;
            if (keys.includes(key)) {
                if (raw !== "fat-saturated" || slots[key]?.raw !== "fat_saturated") {
                    slots[key] = { line: end, prefix: field[1], suffix: field[4], raw };
                    values[key] = field[3];
                }
            } else if (end <= nutrients.length && numeric.test(line.trim()) && !slots[nutrients[end - 1]]) {
                const name = nutrients[end - 1];
                slots[name] = { line: end, prefix: line.match(/^\s*/)[0], suffix: line.match(/\s*$/)[0] };
                values[name] = line.trim();
            }
            end++;
        }
        return { lines, values, slots, end, newline: text.includes("\r\n") ? "\r\n" : "\n" };
    }

    // Preserve unknown metadata, Markdown, key spelling and separators. Only modify changed fields.
    function apply(text, fields) {
        const state = read(text);
        if (!state) throw new Error("marker");
        const extra = [];
        for (const key of keys) {
            if (typeof fields[key] !== "string") continue;
            const value = fields[key].trim();
            if (value === (state.values[key] ?? "")) continue;
            if (key === "barcode" && !value) {
                state.lines[state.slots[key].line] = null;
                continue;
            }
            const output = value || (key === "price-date" ? "0000-00-00" : "0");
            if (!valid(key, output)) throw new Error(key);
            const slot = state.slots[key];
            if (slot) state.lines[slot.line] = slot.prefix + output + slot.suffix;
            else extra.push(key + " " + output);
        }
        state.lines.splice(state.end, 0, ...extra);
        return state.lines.filter(line => line !== null).join(state.newline);
    }

    if (typeof document === "undefined") { module.exports = { read, apply }; return; }
    const button = document.getElementById("food-fields-open");
    const dialog = document.getElementById("food-fields");
    const field = document.getElementById("description");
    if (!button || !field || !dialog) return;
    const form = dialog.querySelector("form");
    const error = form.querySelector("[role=alert]");
    const editor = field.dttCodeMirror;
    const current = () => editor?.getValue() ?? field.value;
    const refresh = () => { button.hidden = !marked(current()); };
    let original;
    field.addEventListener("input", refresh);
    editor?.on("change", refresh);
    refresh();
    button.onclick = () => {
        original = current();
        const state = read(original);
        if (!state) return refresh();
        error.textContent = "";
        for (const key of keys) form.elements.namedItem(key).value = state.values[key] ?? "";
        dialog.showModal();
        form.elements.namedItem("kcal").select();
    };
    form.querySelector("[data-cancel]").onclick = () => dialog.close();
    form.addEventListener("submit", event => {
        event.preventDefault();
        if (original !== current()) { error.textContent = dialog.dataset.changed; return; }
        let updated;
        try { updated = apply(original, Object.fromEntries(new FormData(form))); }
        catch (invalid) {
            error.textContent = dialog.dataset.invalid;
            form.elements.namedItem(invalid.message)?.focus();
            return;
        }
        if (updated !== original) {
            if (editor) editor.replaceRange(updated, { line: 0, ch: 0 }, editor.posFromIndex(original.length), "+food");
            field.value = updated;
            field.dispatchEvent(new Event("input", { bubbles: true }));
        }
        dialog.close();
    });
})();
