(() => {
    const nutrients = ["kcal", "fat", "carbohydrate", "protein", "fiber", "sodium", "fat_saturated", "sugar"];
    const keys = [...nutrients, "default", "price", "price-date", "barcode"];
    const numeric = /^(?:\d+(?:[.,]\d*)?|[.,]\d+)$/;
    const marked = text => /^#food[^\S\r\n]*(?:\r\n?|\n|$)/i.test(text);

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
        const lines = text.split(/\r\n?|\n/);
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
        return { lines, values, slots, end, newline: text.match(/\r\n?|\n/)?.[0] ?? "\n" };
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

    const normalized = text => text.replace(/\r\n/g, "\n");
    function start(text) {
        if (marked(text)) return text;
        if (/^#(?:place|contact)[ \t]*(?:\r?\n|$)/i.test(text)) throw new Error("marker");
        return text ? "#food\n\n" + text : "#food";
    }

    function note(text) {
        const state = read(text);
        return state.lines.slice(state.end + 1).join("\n");
    }

    function update(text, fields) {
        const edited = apply(text, fields);
        if (fields.notes === undefined || normalized(fields.notes) === note(text)) return edited;
        const { lines, end, newline } = read(edited);
        const header = lines.slice(0, end).join(newline);
        return fields.notes ? header + newline + newline + normalized(fields.notes).replaceAll("\n", newline) : header;
    }

    const factors = { kcal: 4.184, sodium: 2.5 };
    function convert(key, value, inverse) {
        if (!value) return "";
        if (!valid(key, value)) throw new Error(key);
        const number = Number(value.replace(",", "."));
        const result = inverse ? number / factors[key] : number * factors[key];
        return String(Number(result.toFixed(6)));
    }

    function adjust(value, step) {
        if (value && !valid("fat", value)) throw new Error("number");
        const n = Math.max(0, Number(value.replace(",", ".")) + Number(step));
        const result = String(Number(n.toFixed(8)));
        return value.includes(",") ? result.replace(".", ",") : result;
    }

    const api = { read, apply, start, note, update, convert, adjust, keys };
    if (typeof document === "undefined") { module.exports = api; return; }
    const dialog = document.getElementById("food-fields");
    if (!dialog) return;
    const $ = selector => dialog.querySelector(selector);
    const form = $("form"), error = $('[role="alert"]'), submit = $('[type="submit"]');
    const input = key => form.elements.namedItem(key);
    const units = [...dialog.querySelectorAll("[data-unit]")];
    const label = field => field.closest("label").querySelector("span");
    const help = $("[data-help]").textContent, applyLabel = submit.textContent;
    let context, active, original, saving = false, dirty = false;
    const alternate = new Map();
    const photos = window.foodPhotos(dialog, text => {
        const notes = input("notes");
        notes.value += (notes.value && !notes.value.endsWith("\n") ? "\n" : "") + text;
        notes.focus();
        dirty = true;
    });

    function select(field) {
        active?.classList.remove("active-number");
        active = field;
        field.classList.add("active-number");
        $("[data-active]").textContent = label(field).textContent;
    }
    form.querySelectorAll('input[inputmode="decimal"]').forEach(field => {
        field.addEventListener("focus", () => select(field));
    });
    form.addEventListener("input", event => {
        if (event.target.closest("[data-nutrition]")) dirty = true;
    });
    for (const button of dialog.querySelectorAll("[data-step]")) button.onclick = () => {
        try {
            active.value = adjust(active.value.trim(), button.dataset.step);
            dirty = true;
            error.textContent = "";
        } catch { error.textContent = dialog.dataset.invalid; }
        active.focus({ preventScroll:true });
    };

    // Keep the exact original if the user only toggles display units.
    function standard(key, value) {
        const prior = alternate.get(key);
        if (!prior) return value;
        return value === prior.shown ? prior.raw : convert(key, value, true);
    }
    for (const button of units) {
        const key = button.dataset.unit, field = input(key);
        button.dataset.base = label(field).textContent;
        button.onclick = () => {
            try {
                const raw = field.value.trim();
                if (alternate.has(key)) {
                    field.value = standard(key, raw);
                    alternate.delete(key);
                } else {
                    const shown = convert(key, raw, false);
                    alternate.set(key, { raw, shown });
                    field.value = shown;
                }
                label(field).textContent = alternate.has(key) ? button.dataset.other : button.dataset.base;
                button.setAttribute("aria-pressed", String(alternate.has(key)));
                error.textContent = "";
                field.select();
                select(field);
            } catch { error.textContent = dialog.dataset.invalid; }
        };
    }

    function open(options) {
        if (dialog.open) return;
        context = options;
        original = start(options.text);
        const state = read(original);
        alternate.clear();
        dirty = false;
        error.textContent = "";
        for (const button of units) {
            button.setAttribute("aria-pressed", "false");
            label(input(button.dataset.unit)).textContent = button.dataset.base;
        }
        for (const key of keys) input(key).value = state.values[key] ?? "";
        input("notes").value = note(original);
        $("[data-photos]").hidden = !options.id;
        dialog.classList.toggle("single", !options.id);
        $("[data-title]").textContent = options.name || "";
        $("[data-help]").textContent = options.help || help;
        submit.textContent = options.saveLabel || applyLabel;
        photos.open(options.id, options.onFiles);
        dialog.showModal();
        dialog.scrollTop = 0;
        select(input("kcal"));
        input("kcal").select();
    }

    const canClose = () => !saving && !photos.busy() && (!(dirty || photos.unused()) || confirm(dialog.dataset.discard));
    $("[data-cancel]").onclick = () => { if (canClose()) dialog.close(); };
    dialog.oncancel = e => { if (!canClose()) e.preventDefault(); };
    dialog.onclose = () => { if (!dialog.open) { photos.close(); context = null; } };
    window.addEventListener("beforeunload", e => {
        if (dialog.open && (dirty || saving || photos.busy() || photos.unused())) { e.preventDefault(); e.returnValue = ""; }
    });
    form.onsubmit = async event => {
        event.preventDefault();
        if (saving || photos.busy()) return;
        if (photos.unused() && !confirm(dialog.dataset.unused)) return;
        let result;
        try {
            const values = Object.fromEntries(new FormData(form));
            for (const key of alternate.keys()) values[key] = standard(key, values[key].trim());
            result = update(original, values);
        } catch (invalid) {
            error.textContent = dialog.dataset.invalid;
            input(invalid.message)?.focus();
            return;
        }
        saving = form.inert = true;
        error.textContent = "";
        try {
            if (result !== context.text) await context.save(result);
            dirty = false;
            dialog.close();
        } catch (failure) {
            if (failure instanceof window.dttSession.SessionExpired) window.dttSession.notice(failure, dialog);
            else error.textContent = failure.message || dialog.dataset.failed;
        } finally { saving = form.inert = false; }
    };
    window.foodFields = { ...api, open };

    const button = document.getElementById("food-fields-open");
    const field = document.getElementById("description");
    if (!button || !field) return;
    const editor = field.dttCodeMirror;
    const current = () => editor?.getValue() ?? field.value;
    function refresh() {
        const text = current();
        button.hidden = /^#(?:contact|place)[ \t]*(?:\r?\n|$)/i.test(text);
        button.textContent = marked(text) ? button.dataset.edit : "+ #food";
    }
    field.addEventListener("input", refresh);
    editor?.on("change", refresh);
    refresh();
    button.onclick = () => {
        const text = current();
        open({ text, id: button.dataset.topic, name: document.querySelector("#topic-edit-form [name=name]")?.value,
            save(updated) {
                if (text !== current()) throw new Error(dialog.dataset.changed);
                if (editor) editor.replaceRange(updated, { line: 0, ch: 0 }, editor.posFromIndex(text.length), "+food");
                field.value = updated;
                field.dispatchEvent(new Event("input", { bubbles: true }));
            }
        });
    };
})();
