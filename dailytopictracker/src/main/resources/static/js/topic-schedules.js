(() => {
    const form = document.querySelector("#schedule-editor");
    if (!form) return;

    const raw = form.elements.expression;
    const preview = form.querySelector("[data-cron-preview]");
    const status = preview.querySelector("[data-preview-status]");
    const times = preview.querySelector("[data-preview-times]");
    const presets = form.querySelector("#schedule-preset");
    const specs = [
        { name: "Minute", min: 0, max: 59 },
        { name: "Hour", min: 0, max: 23 },
        { name: "Day of month", min: 1, max: 31 },
        { name: "Month", min: 1, max: 12, labels: "Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec".split(" ") },
        { name: "Weekday", min: 0, max: 6, labels: "Sun Mon Tue Wed Thu Fri Sat".split(" ") }
    ];

    function create(tag, classes, text = "") {
        const node = document.createElement(tag);
        node.className = classes;
        node.textContent = text;
        return node;
    }

    function numberSelect(label, values, display = String) {
        const select = create("select", "form-select form-select-sm w-auto");
        select.setAttribute("aria-label", label);
        for (const value of values) select.add(new Option(display(value), value));
        return select;
    }

    function buildField(spec) {
        const { name, min, max, labels } = spec;
        const values = Array.from({ length: max - min + 1 }, (_, i) => i + min);
        const label = n => labels?.[n - min] ?? String(n);
        const contains = value => /^\d+$/.test(value) && values.includes(Number(value));
        const field = create("fieldset", "schedule-field rounded border p-1");
        const legend = create("legend", "small fw-semibold float-none w-auto px-1 mb-0", name);
        const modes = create("select", "form-select form-select-sm");
        modes.setAttribute("aria-label", name + " mode");
        for (const [value, text] of Object.entries({ any: "Any (*)", select: "Selected values", step: "Every N",
            range: "Range", custom: "Custom field" })) {
            modes.add(new Option(text, value));
        }

        const checks = create("div", "schedule-values mt-2");
        const wildcard = create("button", "btn btn-sm schedule-value", "*");
        wildcard.type = "button";
        wildcard.setAttribute("aria-label", "Any " + name.toLowerCase());
        wildcard.addEventListener("click", () => {
            boxes.forEach(input => { input.checked = false; });
            updateExpression();
        });
        checks.append(wildcard);
        const boxes = values.map(value => {
            const input = create("input", "btn-check");
            input.type = "checkbox";
            input.id = "cron-" + name.toLowerCase().replaceAll(" ", "-") + "-" + value;
            input.value = String(value);
            const button = create("label", "btn btn-sm schedule-value", label(value));
            button.htmlFor = input.id;
            checks.append(input, button);
            return input;
        });
        const step = numberSelect(name + " step", Array.from({ length: values.length }, (_, i) => i + 1));
        step.classList.add("mt-2");
        const range = create("div", "flex-wrap align-items-center gap-1 mt-2");
        const start = numberSelect(name + " range start", values, label);
        const end = numberSelect(name + " range end", values, label);
        range.append(start, create("span", "small", "to"), end);
        const custom = create("input", "form-control form-control-sm font-monospace mt-2");
        custom.maxLength = raw.maxLength;
        custom.setAttribute("aria-label", name + " custom field");
        const editors = { select: checks, step, range, custom };
        function showMode() {
            for (const [type, editor] of Object.entries(editors)) {
                editor.hidden = modes.value !== type;
            }
            range.classList.toggle("d-flex", modes.value === "range");
        }

        function load(token) {
            const every = /^\*\/(\d+)$/.exec(token);
            const between = /^(\d+)-(\d+)$/.exec(token);
            const exact = token.split(",");
            if (token === "*") {
                modes.value = "any";
                boxes.forEach(input => { input.checked = false; });
            } else if (every && Number(every[1]) >= 1 && Number(every[1]) <= values.length) {
                modes.value = "step";
                step.value = String(Number(every[1]));
            } else if (between && contains(between[1]) && contains(between[2])) {
                modes.value = "range";
                start.value = String(Number(between[1]));
                end.value = String(Number(between[2]));
            } else if (exact.every(contains)) {
                modes.value = "select";
                boxes.forEach(input => { input.checked = exact.map(Number).includes(Number(input.value)); });
            } else {
                modes.value = "custom";
                custom.value = token;
            }
            showMode();
        }

        function val() {
            switch (modes.value) {
                case "select": {
                    const selected = boxes.filter(input => input.checked).map(input => input.value);
                    wildcard.setAttribute("aria-pressed", String(selected.length === 0));
                    return selected.join(",") || "*";
                }
                case "step": return "*/" + step.value;
                case "range": return start.value + "-" + end.value;
                case "custom": return custom.value.trim() || "*";
                default: return "*";
            }
        }

        end.value = String(max);
        step.value = "2";
        field.append(legend, modes, checks, step, range, custom);
        modes.addEventListener("change", () => {
            showMode();
            updateExpression();
        });
        for (const editor of [checks, step, range]) editor.addEventListener("change", updateExpression);
        custom.addEventListener("input", updateExpression);
        form.querySelector("[data-cron-fields]").append(field);
        return { load, val };
    }

    const fields = specs.map(buildField);
    let previewRequest;
    let delayedPreview;

    function updatePreview(incomplete = false) {
        previewRequest?.abort();
        clearTimeout(delayedPreview);
        times.replaceChildren();
        status.classList.remove("text-danger");
        if (incomplete) {
            status.textContent = "Choose a value for each field.";
            return;
        }
        status.textContent = "Checking…";
        delayedPreview = setTimeout(async () => {
            const request = new AbortController();
            previewRequest = request;
            try {
                const url = new URL(form.dataset.preview, location.href);
                url.searchParams.set("expression", raw.value);
                const response = await fetch(url, { signal: request.signal });
                if (!response.ok && response.status !== 400) throw new Error();
                const data = await response.json();
                if (request.signal.aborted) return;
                status.classList.toggle("text-danger", Boolean(data.error));
                status.textContent = data.error ?? (data.times.length === 0 ? "No upcoming occurrences." : "");
                times.replaceChildren(...data.times.map(time => create("li", "", time)));
            } catch {
                if (!request.signal.aborted) status.textContent = "Could not load the preview.";
            }
        }, 200);
    }

    function updateExpression() {
        presets.value = "";
        const tokens = fields.map(field => field.val());
        const incomplete = tokens.some(token => token === "");
        raw.value = tokens.join(" ");
        raw.setCustomValidity(incomplete ? "Choose a value for each field." : "");
        updatePreview(incomplete);
    }

    function loadFields() {
        raw.setCustomValidity("");
        const tokens = raw.value.trim().split(/\s+/);
        if (tokens.length === fields.length) fields.forEach((field, index) => field.load(tokens[index]));
        updatePreview();
    }

    raw.addEventListener("input", () => {
        presets.value = "";
        loadFields();
    });
    presets.addEventListener("change", () => {
        if (!presets.value) return;
        raw.value = presets.value;
        loadFields();
    });
    loadFields();
    form.querySelector("[data-cron-controls]").hidden = false;
    preview.hidden = false;
})();
