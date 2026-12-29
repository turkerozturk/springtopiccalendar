(() => {
    const day = 86400000;
    const iso = ms => new Date(ms).toISOString().slice(0, 10);
    const stamp = date => Date.parse(date + "T00:00:00Z");
    // Project calendar dates on UTC so the browser timezone and DST cannot shift the labels.
    function labels(from, through) {
        const dates = [];
        for (let ms = stamp(from); ms <= stamp(through); ms += day) dates.push(iso(ms));
        return dates;
    }
    function series(raw, dates) {
        const values = new Map(raw.split(",").map(item => item.split(":")));
        return dates.map(date => Number(values.get(date) ?? 0));
    }
    function duration(value) {
        const seconds = Math.round(value);
        return [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
            .map(n => String(n).padStart(2, "0")).join(":");
    }
    if (typeof document === "undefined") { module.exports = { labels, series, duration }; return; }
    const panel = document.getElementById("tag-trend");
    if (!panel || !window.Chart) return;
    const get = selector => panel.querySelector(selector);
    const start = stamp(panel.dataset.from), finish = stamp(panel.dataset.through);
    const windowDays = 366;
    let last = finish, chart;
    const lines = [];
    for (const row of document.querySelectorAll("#time-tag-table tbody tr")) {
        if (!row.dataset.days) continue;
        const color = row.querySelector(".time-chart-swatch").style.backgroundColor;
        const label = document.createElement("label");
        label.className = "border rounded small px-2 py-1 text-break";
        const check = document.createElement("input");
        check.type = "checkbox";
        check.checked = lines.length < 6;
        check.style.accentColor = color;
        check.addEventListener("change", draw);
        label.append(check, " ", row.querySelector(".time-chart-swatch").cloneNode(true), row.dataset.timeLabel);
        get("[data-lines]").append(label);
        lines.push({ name: row.dataset.timeLabel, color, check, raw: row.dataset.days });
    }
    if (!lines.length) return;
    panel.hidden = false;
    if (finish - start >= windowDays * day) {
        get("[data-pages]").hidden = false;
        get("[data-pages]").classList.add("d-flex");
    }
    get("[data-older]").onclick = () => { last -= windowDays * day; draw(); };
    get("[data-newer]").onclick = () => { last = Math.min(finish, last + windowDays * day); draw(); };
    for (const [action, limit] of [["top", 6], ["all", lines.length], ["clear", 0]]) {
        get("[data-" + action + "]").onclick = () => {
            lines.forEach(({ check }, i) => check.checked = i < limit);
            draw();
        };
    }
    const fold = s => s.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("ı", "i");
    get("input[type=search]").oninput = event => {
        const term = fold(event.target.value.trim());
        for (const line of lines) line.check.parentElement.hidden = !fold(line.name).includes(term);
    };

    function draw() {
        const first = Math.max(start, last - (windowDays - 1) * day);
        const dates = labels(iso(first), iso(last));
        get("[data-older]").disabled = first <= start;
        get("[data-newer]").disabled = last >= finish;
        get("[data-dates]").textContent = dates[0] + " – " + dates[dates.length - 1];
        const data = {
            labels: dates,
            datasets: lines.filter(line => line.check.checked).map(line => ({
                label: line.name, data: series(line.raw, dates), borderColor: line.color, backgroundColor: line.color,
                fill: false, borderWidth: 2, pointRadius: dates.length > 45 ? 0 : 3, pointHoverRadius: 5
            }))
        };
        if (chart) { chart.data = data; chart.update(); return; }
        chart = new Chart(get("canvas"), {
            type: "line", data, options: {
                maintainAspectRatio: false, animation: false,
                interaction: { mode: "index", intersect: false },
                scales: {
                    x: { ticks: { maxTicksLimit: 10, maxRotation: 35 } },
                    y: { beginAtZero: true, ticks: { precision: 0, callback: duration } }
                },
                plugins: {
                    legend: { display: false },
                    tooltip: { callbacks: { label: item => item.dataset.label + " · " + duration(item.raw) } }
                }
            }
        });
    }
    draw();
})();
