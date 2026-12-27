(() => {
    const host = document.getElementById("food-plan");
    if (!host) return;
    const labels = host.dataset;
    const key = "dtt.food-plan.1." + labels.scope + "." + labels.day;
    const form = host.querySelector("form");
    const search = host.querySelector("#plan-search");
    const food = host.querySelector("#plan-food");
    const portion = host.querySelector("#plan-portion");
    const status = host.querySelector("#plan-status");
    const clear = host.querySelector("[data-clear]");
    const cancel = host.querySelector("[data-cancel]");
    const submit = host.querySelector("[data-submit]");
    const message = host.querySelector("[data-status]");
    const warning = host.querySelector("[data-warning]");
    const items = host.querySelector("[data-items]");
    const fold = s => s.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("ı", "i");
    const choices = [...food.options].map(option => ({ option, text: fold(option.textContent) }));
    const options = new Map(choices.map(c => [c.option.value, c.option]));
    let rows = [], editing = null, busy = false, changedElsewhere = false;
    let stored, restoreFailed = false;
    const report = () => document.getElementById("food-report");

    function showStatus() {
        status.value = String(rows.find(row => row.topicId === food.value)?.status ?? 0);
    }
    function filter() {
        const terms = fold(search.value.trim()).split(/\s+/);
        const found = choices.filter(c => terms.every(term => c.text.includes(term)));
        food.replaceChildren(...found.map(c => c.option));
        food.selectedIndex = terms[0] && found.length ? 0 : -1;
        showStatus();
        message.textContent = found.length ? "" : labels.nothing;
    }
    function edit(id) {
        const row = rows.find(r => r.topicId === id);
        editing = row ? id : null;
        food.disabled = search.disabled = false;
        search.value = "";
        filter();
        if (row) {
            food.value = id;
            search.value = options.get(id).dataset.name;
            food.disabled = search.disabled = true;
        }
        cancel.hidden = !row;
        submit.textContent = row ? labels.replace : labels.add;
        status.value = String(row?.status ?? 0);
        portion.value = row?.portion ?? "";
        portion.setCustomValidity("");
        if (row) { portion.focus(); portion.select(); }
        else search.focus();
    }

    function render() {
        items.replaceChildren();
        clear.hidden = !rows.length;
        for (const row of rows) {
            const group = document.createElement("div");
            group.className = "btn-group";
            const name = options.get(row.topicId).dataset.name;
            const button = document.createElement("button");
            button.className = "btn btn-sm btn-outline-primary text-break";
            button.textContent = name + " · " + row.portion;
            button.title = labels.edit;
            button.onclick = () => edit(row.topicId);
            const remove = document.createElement("button");
            remove.className = "btn btn-sm btn-outline-secondary";
            remove.textContent = "×";
            remove.title = labels.remove + " " + name;
            remove.setAttribute("aria-label", remove.title);
            remove.onclick = () => calculate(rows.filter(r => r !== row));
            group.append(button, remove);
            items.append(group);
        }
    }

    function save() {
        try {
            if (changedElsewhere || localStorage.getItem(key) !== stored) {
                warning.textContent = labels.other;
                return;
            }
            if (rows.length) localStorage.setItem(key, JSON.stringify(rows));
            else localStorage.removeItem(key);
            stored = localStorage.getItem(key);
        } catch { warning.textContent = labels.private; }
    }

    function protectDraft() {
        // A transient failure on page load must not turn the next addition into an overwrite.
        restoreFailed = true;
        warning.textContent = labels.restore;
        submit.disabled = true;
        clear.hidden = false;
    }

    async function calculate(next, restoring = false) {
        if (busy) return;
        busy = true;
        form.querySelector("fieldset").disabled = true;
        items.inert = true;
        message.textContent = labels.busy;
        try {
            const response = await window.dttSession.write(labels.url, {
                method: "POST", headers: { "Content-Type": "application/json" },
                body: JSON.stringify(next), signal: AbortSignal.timeout(20000)
            });
            if (response.status === 400 && !restoring) { message.textContent = labels.bad; return; }
            if (!response.ok) throw new Error();
            const incoming = new DOMParser().parseFromString(await response.text(), "text/html").getElementById("food-report");
            if (!incoming?.querySelector("#caloriesTable")) throw new Error();
            const old = report();
            const filters = [...old.querySelectorAll(".status-filter")].map(e => e.checked);
            const table = old.querySelector("#caloriesTable");
            if (window.DataTable?.isDataTable(table)) $(table).DataTable().destroy();
            incoming.querySelectorAll(".status-filter").forEach((e, i) => { e.checked = filters[i] ?? true; });
            old.replaceWith(incoming);
            initFoodTable();
            if (restoreFailed) {
                restoreFailed = false;
                submit.disabled = false;
                warning.textContent = "";
            }
            rows = next;
            render();
            if (!restoring) save();
            message.textContent = "";
            if (!restoring) edit(null);
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error, host);
            if (restoring) protectDraft();
            message.textContent = labels.error;
        } finally {
            form.querySelector("fieldset").disabled = false;
            items.inert = false;
            busy = false;
            if (!editing && !restoring && !message.textContent) search.focus();
        }
    }

    form.addEventListener("submit", event => {
        event.preventDefault();
        if (busy || restoreFailed || !food.value) return;
        const topicId = food.value;
        const value = portion.value.replace(/\s/g, "").toLowerCase();
        const existing = rows.find(row => row.topicId === topicId);
        const combined = existing && !editing ? existing.portion + "+" + value : value;
        if (!value || combined.length > 2048) {
            portion.setCustomValidity(labels.bad);
            portion.reportValidity();
            return;
        }
        const replacement = { topicId, portion: combined, status: Number(status.value) };
        calculate(existing ? rows.map(r => r === existing ? replacement : r) : [...rows, replacement]);
    });
    search.addEventListener("input", filter);
    search.addEventListener("keydown", event => {
        if (event.key === "ArrowDown") { event.preventDefault(); food.focus(); }
        if (event.key === "Enter") { event.preventDefault(); if (food.value) portion.focus(); }
    });
    food.addEventListener("change", showStatus);
    food.addEventListener("keydown", event => {
        if (event.key === "Enter") { event.preventDefault(); portion.focus(); }
    });
    food.addEventListener("dblclick", () => portion.focus());
    portion.addEventListener("input", () => portion.setCustomValidity(""));
    document.addEventListener("click", event => {
        const button = event.target.closest("[data-plan-edit]");
        if (button && !busy) edit(button.dataset.planEdit);
    });
    cancel.onclick = () => edit(null);
    clear.onclick = () => { if (confirm(labels.confirm)) calculate([]); };
    host.querySelector("#plan-day").onchange = event => {
        if (!event.target.value) return;
        const url = new URL(labels.url, location.href);
        url.searchParams.set("day", event.target.value);
        location.assign(url);
    };
    window.addEventListener("storage", e => {
        if (e.key !== key) return;
        changedElsewhere = true;
        warning.textContent = labels.other;
    });

    filter();
    try {
        stored = localStorage.getItem(key);
        if (!stored) return;
        const draft = JSON.parse(stored);
        if (!Array.isArray(draft) || draft.some(r => !r || typeof r.topicId !== "string" ||
                typeof r.portion !== "string" || ![0, 1, 2].includes(r.status))) return protectDraft();
        const available = draft.filter(row => options.has(row.topicId));
        if (available.length !== draft.length) warning.textContent = labels.missing;
        if (available.length) calculate(available, true);
        else if (draft.length) protectDraft();
    } catch {
        if (stored) protectDraft();
        else warning.textContent = labels.private;
    }
})();
