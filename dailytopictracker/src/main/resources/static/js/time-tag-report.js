(() => {
    const dialog = document.getElementById("tag-members-dialog");
    const title = document.getElementById("tag-members-title");
    const content = dialog.querySelector("[data-tag-members-body]");
    document.addEventListener("click", event => {
        const button = event.target.closest("[data-tag-members]");
        if (!button) return;
        const template = document.getElementById(button.dataset.tagMembers);
        title.textContent = "Topics for " + template.dataset.tagName;
        content.replaceChildren(template.content.cloneNode(true));
        dialog.showModal();
    });
    document.addEventListener("dtt-topic-tags-saved", () => location.reload());

    const collator = new Intl.Collator(document.documentElement.lang, { sensitivity: "base", numeric: true });
    for (const table of document.querySelectorAll("[data-report-sort]")) {
        const headings = table.querySelectorAll("[data-report-column]");
        for (const button of headings) {
            button.addEventListener("click", () => {
                const key = Number(button.dataset.reportColumn);
                const numeric = button.hasAttribute("data-numeric");
                const header = button.closest("th");
                const current = header.getAttribute("aria-sort");
                const direction = current === "ascending" ? -1 : current === "descending" ? 1 : numeric ? -1 : 1;
                headings.forEach(item => item.closest("th").removeAttribute("aria-sort"));
                header.setAttribute("aria-sort", direction > 0 ? "ascending" : "descending");
                const body = table.tBodies[0];
                const value = row => row.cells[key].dataset.sortValue ?? row.cells[key].textContent.trim();
                const rows = [...body.rows].sort((left, right) => {
                    const a = value(left);
                    const b = value(right);
                    if (!numeric) return direction * collator.compare(a, b);
                    return BigInt(a) === BigInt(b) ? 0 : (BigInt(a) < BigInt(b) ? -1 : 1) * direction;
                });
                body.append(...rows);
            });
        }
    }
})();
