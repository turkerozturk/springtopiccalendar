(() => {
    const fold = value => value.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("ı", "i");

    document.querySelectorAll("[data-parent-filter-box]").forEach(box => {
        const input = box.querySelector("[data-parent-filter]");
        const status = box.querySelector("[data-parent-filter-status]");
        const select = document.getElementById(input.getAttribute("aria-controls"));
        const options = Array.from(select.options);
        const searchable = options.map(option => ({ option, text: fold(option.textContent) }));

        function filter() {
            const terms = fold(input.value.trim()).split(/\s+/).filter(Boolean);
            const selected = select.value;
            const matches = searchable.filter(item => item.option.value && terms.every(term => item.text.includes(term)));
            const visible = new Set(matches.map(item => item.option));
            // Keep the current choice and the top-level option available while searching.
            select.replaceChildren(...options.filter(option => !option.value || option.value === selected || visible.has(option)));
            select.value = selected;
            status.textContent = !terms.length ? "" : matches.length ? matches.length + " matching lists" : "No matching lists";
        }

        input.addEventListener("input", filter);
        select.addEventListener("change", filter);
        input.addEventListener("keydown", event => {
            if (event.key === "Enter") {
                event.preventDefault();
                select.focus();
            }
        });
        box.hidden = false;
    });
})();
