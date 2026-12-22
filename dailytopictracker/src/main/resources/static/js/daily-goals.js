(() => {
    const date = document.querySelector("[data-goal-date]");
    date?.addEventListener("change", () => {
        if (date.validity.valid) date.form.requestSubmit();
    });
    if (date) {
        window.addEventListener("pageshow", event => { if (event.persisted) location.reload(); });
        for (const event of ["stopwatch-saved", "countdown-saved"]) {
            document.addEventListener(event, () => location.reload());
        }
    }
    const form = document.getElementById("goal-editor");
    if (!form) return;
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
        form.querySelector("[data-tag-count]").textContent = tags.querySelectorAll("input:checked").length + " selected";
        filterTargets();
    }
    function showRule() {
        const limit = rule.value === "LIMIT";
        for (const field of fields) field.min = limit ? "0" : "1";
        document.getElementById("goal-help").textContent = (limit
            ? "At the limit you\u2019ll see a reminder. Going over is allowed. Rewards are calculated after the day ends."
            : rule.value === "ALL" ? "Meet all filled targets to earn this goal." : "Meet any one target to earn this goal.")
            + " Leave unused fields empty.";
        fields[0].setCustomValidity(fields.some(field => field.value !== "") ? "" : "Enter at least one threshold.");
    }
    scope.addEventListener("change", showScope);
    rule.addEventListener("change", showRule);
    fields.forEach(field => field.addEventListener("input", showRule));
    filter.addEventListener("input", filterTargets);
    filter.addEventListener("keydown", event => { if (event.key === "Enter") event.preventDefault(); });
    tags.addEventListener("change", showTags);
    window.addEventListener("pageshow", () => { showScope(); showTags(); showRule(); });
})();
