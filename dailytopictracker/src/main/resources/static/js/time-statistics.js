(() => {
    const tools = document.querySelector("[data-time-tag-tools]");
    if (tools) {
        tools.hidden = false;
        tools.classList.add("d-flex");
        const search = tools.querySelector("[data-time-tag-search]");
        const choices = [...tools.parentElement.querySelectorAll("fieldset label")];
        const fold = text => text.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("ı", "i");
        const filter = () => {
            const query = fold(search.value.trim());
            for (const label of choices) {
                label.hidden = !label.querySelector("input").checked && !fold(label.textContent).includes(query);
                label.classList.toggle("d-flex", !label.hidden);
            }
        };
        search.addEventListener("input", filter);
        search.addEventListener("keydown", event => { if (event.key === "Enter") event.preventDefault(); });
        tools.querySelector("[data-time-tag-clear]").addEventListener("click", () => {
            choices.forEach(label => { label.querySelector("input").checked = false; });
            search.value = "";
            filter();
        });
        tools.parentElement.querySelector("fieldset").addEventListener("change", filter);
    }

    if (!window.Chart) return;

    function swatch(color) {
        const sample = document.createElement("span");
        sample.className = "time-chart-swatch";
        sample.style.backgroundColor = color;
        sample.setAttribute("aria-hidden", "true");
        return sample;
    }

    const number = new Intl.NumberFormat();
    const duration = value => [value / 3600n, value / 60n % 60n, value % 60n]
        .map(part => String(part).padStart(2, "0")).join(":");

    for (const charts of document.querySelectorAll("[data-time-table]")) {
        const table = document.getElementById(charts.dataset.timeTable);
        if (!table) continue;
        const rows = [...table.tBodies[0].rows].map((row, index) => {
            const color = "hsl(" + (index * 137.508 % 360) + " 63% 52%)";
            const label = row.dataset.timeLabel ?? row.cells[0].textContent + " · " + row.cells[1].textContent;
            row.cells[0].prepend(swatch(color));
            return { label, color, seconds: BigInt(row.dataset.seconds), additions: BigInt(row.dataset.additions ?? "0") };
        });

        for (const panel of charts.querySelectorAll("[data-time-chart]")) {
            const metric = panel.dataset.timeChart;
            const format = metric === "seconds" ? duration : value => number.format(value);
            const matching = rows.filter(row => row[metric] > 0n)
                .sort((a, b) => a[metric] === b[metric] ? 0 : a[metric] > b[metric] ? -1 : 1);
            if (!matching.length) continue;
            const limit = Number(charts.dataset.topicLimit);
            const entries = limit > 0 ? matching.slice(0, limit) : matching;
            if (matching.length > entries.length) {
                const rest = matching.slice(entries.length);
                entries.push({
                    label: "Other topics (" + rest.length + ")",
                    color: "#6c757d",
                    [metric]: rest.reduce((sum, row) => sum + row[metric], 0n)
                });
            }
            charts.hidden = false;
            panel.hidden = false;
            const legend = panel.querySelector("[data-time-legend]");
            legend.replaceChildren(...entries.map(item => {
                const row = document.createElement("li");
                row.append(swatch(item.color), document.createTextNode(item.label + " · " + format(item[metric])));
                return row;
            }));
            new Chart(panel.querySelector("canvas"), {
                type: "pie",
                data: {
                    labels: entries.map(item => item.label),
                    datasets: [{
                        data: entries.map(item => Number(item[metric])),
                        backgroundColor: entries.map(item => item.color)
                    }]
                },
                options: {
                    animation: false,
                    plugins: {
                        legend: { display: false },
                        tooltip: { callbacks: { label: ({ dataIndex }) => format(entries[dataIndex][metric]) } }
                    }
                }
            });
        }
    }
})();
