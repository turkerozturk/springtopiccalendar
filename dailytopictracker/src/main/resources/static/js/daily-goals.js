(() => {
    const date = document.querySelector("[data-goal-date]");
    date?.addEventListener("change", () => {
        if (date.validity.valid) date.form.requestSubmit();
    });
    if (date || document.querySelector("[data-goal-report]")) {
        window.addEventListener("pageshow", event => { if (event.persisted) location.reload(); });
        for (const event of ["stopwatch-saved", "countdown-saved"]) {
            document.addEventListener(event, () => location.reload());
        }
    }
    const form = document.getElementById("goal-editor");
    if (!form) return;
    const period = form.dataset.period === "true";
    if (period) {
        const { starts, ends } = form.elements;
        const constrain = () => { ends.min = starts.value || "0001-01-01"; };
        starts.addEventListener("input", constrain);
        constrain();
        for (const preset of form.querySelectorAll("[data-through]")) preset.onclick = () => {
            starts.value = preset.dataset.from;
            ends.value = preset.dataset.through;
            constrain();
        };
    }
    const scope = document.getElementById("goal-scope");
    const rule = document.getElementById("goal-rule");
    const filter = document.getElementById("goal-filter");
    const tags = form.querySelector("[data-scope=TAGS]");
    const fields = [...form.querySelectorAll("[data-threshold]")];
    const fold = text => text.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("\u0131", "i");
    function filterTargets() {
        const term = fold(filter.value.trim());
        const active = form.querySelector("[data-scope]:not([disabled])");
        for (const item of active.querySelectorAll(".goal-tag, option")) {
            const fixed = item.matches("option") ? !item.value || item.selected : item.querySelector("input").checked;
            item.hidden = !fixed && !fold(item.textContent).includes(term);
        }
    }
    function showScope() {
        for (const control of form.querySelectorAll("[data-scope]")) {
            control.disabled = control.hidden = control.dataset.scope !== scope.value;
        }
        filter.value = "";
        filter.hidden = false;
        filterTargets();
    }
    function showTags() {
        form.querySelector("[data-tag-count]").textContent = tags.querySelectorAll("input:checked").length + " " + form.dataset.selected;
        filterTargets();
    }
    function showRule() {
        const limit = rule.value === "LIMIT";
        for (const field of fields) {
            const time = period && ["hours","minutes"].includes(field.name);
            field.min = limit || time ? "0" : "1";
        }
        const d = form.dataset;
        document.getElementById("goal-help").textContent = limit ? d.limit : rule.value === "ALL" ? d.every : d.any;
        fields[0].setCustomValidity(fields.some(field => field.value !== "") ? "" : d.need);
    }
    scope.addEventListener("change", showScope);
    rule.addEventListener("change", showRule);
    fields.forEach(field => field.addEventListener("input", showRule));
    filter.addEventListener("input", filterTargets);
    filter.addEventListener("keydown", event => { if (event.key === "Enter") event.preventDefault(); });
    tags.addEventListener("change", showTags);
    window.addEventListener("pageshow", () => { showScope(); showTags(); showRule(); });
})();
