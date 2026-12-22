document.addEventListener("DOMContentLoaded", () => {
    const { fold, apply, bind } = window.dttSelectFilter;
    const filter = document.querySelector("[data-review-filter]");
    filter?.addEventListener("input", () => {
        const text = fold(filter.value.trim());
        for (const row of filter.parentElement.querySelectorAll("tbody tr")) {
            row.hidden = !fold(row.cells[0].textContent).includes(text);
        }
    });

    const form = document.getElementById("pattern-form");
    if (!form) return;
    function changed() {
        const results = document.getElementById("pattern-results");
        if (results) {
            results.hidden = true;
            document.querySelector("[data-updated]").hidden = false;
        }
    }
    const rules = [...form.querySelectorAll("[data-topic-rule]")].map(section => {
        const input = section.querySelector("[data-filter]");
        const topics = section.querySelector("[data-topic]");
        const mode = section.querySelector("[data-mode]");
        const threshold = section.querySelector("[data-threshold]");
        const minutes = threshold.querySelector("input");
        const update = () => {
            threshold.hidden = mode.value !== "MINUTES";
            minutes.disabled = threshold.hidden;
        };
        function search() {
            const selected = topics.value;
            apply(topics, input.value);
            if (topics.value !== selected) changed();
        }
        bind(input, topics, search);
        mode.addEventListener("change", update);
        update();
        return { input, topics, mode, minutes, update, search };
    });
    form.addEventListener("input", e => { if (!e.target.hasAttribute("data-filter")) changed(); });
    const swap = form.querySelector("[data-swap]");
    swap.hidden = false;
    swap.addEventListener("click", () => {
        const [a, b] = rules;
        for (const rule of rules) {
            rule.input.value = "";
            rule.search();
        }
        for (const key of ["topics", "mode", "minutes"]) {
            [a[key].value, b[key].value] = [b[key].value, a[key].value];
        }
        a.update();
        b.update();
        changed();
    });
});
