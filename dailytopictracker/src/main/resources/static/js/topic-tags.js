(() => {
    const fold = value => value.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("ı", "i");
    document.querySelectorAll("[data-tag-filter-input]").forEach(input => {
        const target = document.getElementById(input.dataset.tagFilterInput);
        const items = [...target.querySelectorAll("[data-filter-text]")];
        input.hidden = false;
        input.addEventListener("input", () => {
            const needle = fold(input.value.trim());
            items.forEach(item => {
                item.hidden = !fold(item.dataset.filterText).includes(needle) && !item.querySelector(":checked");
            });
        });
    });

    const operation = document.getElementById("tag-operation");
    if (!operation) return;
    const lines = document.getElementById("tag-lines");
    const destination = document.getElementById("tag-destination");
    const update = () => {
        const rename = operation.value === "RENAME";
        destination.hidden = !rename;
        destination.querySelector("input").required = rename;
    };
    operation.addEventListener("change", update);
    update();

    document.querySelectorAll("[data-insert-tag]").forEach(button => {
        button.addEventListener("click", () => {
            const tag = button.dataset.insertTag;
            if (operation.value === "RENAME") {
                lines.value = tag;
            } else if (!lines.value.split(/\r?\n/).some(line => line.trim() === tag)) {
                lines.value = [lines.value.trimEnd(), tag].filter(Boolean).join("\n");
            }
            lines.focus();
        });
    });
})();
