window.dttCommandEditor = function (input, sentences, refresh) {
    const tools = window.dttCommandTools;
    const get = id => document.getElementById(id);
    const option = get("command-values"), panel = get("value-panel"), chips = get("value-items");
    const status = get("value-status"), apply = get("apply-quotes"), labels = panel.dataset;
    const enabled = () => option.checked && !sentences.checked;
    let db, loading, failed;
    try { option.checked = localStorage.getItem("dtt.commandValues") === "1"; } catch {}
    option.addEventListener("change", () => {
        try { localStorage.setItem("dtt.commandValues", option.checked ? "1" : "0"); } catch {}
        failed = false;
        refresh();
    });

    function change(source, range) {
        if (!range || input.readOnly || input.value !== source) return;
        const {value, start, end} = range;
        if (source.length + value.length - end + start > input.maxLength) {
            get("command-message").textContent = labels.long;
            return;
        }
        input.setRangeText(value, start, end, "end");
        input.focus();
        input.dispatchEvent(new Event("input", {bubbles: true}));
    }

    for (const button of document.querySelectorAll("[data-word]")) {
        button.addEventListener("mousedown", event => event.preventDefault());
        button.onclick = () => change(input.value,
            tools.edit(input.value, input.selectionStart, input.selectionEnd, button.dataset.word));
    }

    async function load() {
        loading = true;
        try {
            const response = await fetch(labels.url, {cache: "no-store"});
            if (!response.ok) throw new Error();
            db = tools.catalog(await response.json());
        } catch {
            failed = true;
        } finally {
            loading = false;
            if (enabled() && !input.readOnly) refresh();
        }
    }

    function prepare() {
        option.disabled = sentences.checked || input.readOnly;
        panel.hidden = !enabled();
        chips.replaceChildren();
        apply.hidden = true;
        apply.onclick = null;
        status.textContent = "";
        const source = input.value;
        if (!enabled() || !source.trim()) return source;
        if (!db) {
            status.textContent = failed ? labels.error : labels.loading;
            if (!loading && !failed) load();
            return null;
        }
        const result = tools.prepare(source, db);
        for (const item of result.items) {
            const button = document.createElement("button");
            button.type = "button";
            button.className = "btn btn-sm btn-outline-primary text-break";
            button.textContent = (item.topic.food ? "🍴 " : "") + item.topic.name + " " + (item.value || "+");
            button.onclick = () => open(source, item);
            chips.append(button);
        }
        if (result.ambiguous || result.orphan || result.text.length > input.maxLength) {
            status.textContent = result.text.length > input.maxLength ? labels.long : labels.check;
            return null;
        }
        apply.hidden = source === result.text;
        apply.onclick = () => change(source, {start: 0, end: source.length, value: result.text});
        return result.text;
    }

    const dialog = get("command-value-dialog"), field = get("value-input");
    const list = get("portion-list"), total = get("portion-total"), add = get("add-portion");
    const error = get("value-invalid");
    let selected, original, active;
    function open(source, item) {
        if (input.readOnly) return;
        original = source;
        selected = item;
        get("value-title").textContent = item.topic.name;
        get("food-portions").hidden = !item.topic.food;
        field.value = item.value;
        rebuild();
        dialog.showModal();
        field.select();
    }
    function row({meal = "", grams = "", times = "1"} = {}) {
        const node = get("portion-row").content.firstElementChild.cloneNode(true);
        const fields = node.querySelectorAll("input");
        fields[0].value = meal;
        fields[1].value = grams;
        fields[2].value = times;
        node.onfocusin = () => active = fields[1];
        node.oninput = combine;
        node.querySelector("button").onclick = () => {
            node.remove();
            active = list.lastElementChild?.querySelectorAll("input")[1];
            combine();
        };
        list.append(node);
        active = fields[1];
    }
    function combine() {
        field.value = Array.from(list.children, node => {
            const [meal, grams, times] = node.querySelectorAll("input");
            return meal.value.toLowerCase() + grams.value.trim() + (times.value === "1" ? "" : "x" + times.value.trim());
        }).join("+");
        validate();
    }
    function rebuild() {
        list.replaceChildren();
        active = null;
        if (selected.topic.food) {
            const raw = field.value.trim();
            if (!raw) row();
            else tools.terms(raw.replace(/^\+/, ""))?.forEach(row);
        }
        validate();
    }
    function validate() {
        const raw = field.value.trim();
        let valid = !raw || tools.number.test(raw);
        total.textContent = "";
        if (selected.topic.food) {
            const parts = tools.terms(raw.replace(/^\+/, ""));
            const decimal = s => Number(s.replace(",", "."));
            valid = !raw || (raw.startsWith("-") && valid);
            if (parts) {
                const sum = parts.reduce((s, p) => s + decimal(p.grams) * decimal(p.times), 0);
                valid = Number.isFinite(sum) && parts.every(p => decimal(p.grams) > 0 && decimal(p.times) > 0);
                if (valid) total.textContent = "≈ " + Number(sum.toPrecision(12)) + " g";
            }
            // Keep the individual fields unambiguous (a multiplier cannot be a second term).
            for (const node of list.children) {
                const [meal, grams, times] = node.querySelectorAll("input");
                const positive = input => tools.number.test(input.value.trim()) && !/^[+-]/.test(input.value.trim());
                if (raw && (!/^[a-z]?$/i.test(meal.value) || !positive(grams) || !positive(times))) valid = false;
            }
            if (!valid) total.textContent = "";
            add.disabled = !parts || !valid;
        }
        error.hidden = valid;
        return valid;
    }
    field.oninput = rebuild;
    add.onclick = () => {
        row();
        combine();
        active.focus();
    };
    for (const delta of [-100, -50, -10, -1, 1, 10, 50, 100]) {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "btn btn-sm btn-outline-secondary";
        button.textContent = (delta > 0 ? "+" : "") + delta;
        button.onclick = () => {
            const target = active && (list.children.length > 1 || !tools.number.test(field.value) && field.value) ? active : field;
            const next = tools.step(target.value, delta);
            if (next === null) return;
            target.value = next;
            if (target === field) rebuild();
            else combine();
        };
        get("value-steps").append(button);
    }
    get("value-close").onclick = () => dialog.close();
    dialog.querySelector("form").onsubmit = event => {
        event.preventDefault();
        if (!validate()) return;
        dialog.close();
        change(original, {...selected, value: tools.render(selected, field.value.trim())});
    };
    return {prepare, enabled, option, updateLabel: labels.update};
};
