(() => {
    // Map the server's civil clock onto elapsed milliseconds even when the browser is in another zone.
    function clock(offset, transition, after) {
        const zoneAt = instant => instant < transition ? offset : after;
        function display(instant) {
            return new Date(instant + zoneAt(instant)).toISOString().slice(0, 19);
        }
        function parse(value, previous) {
            const local = Date.parse(value + "Z");
            if (!Number.isFinite(local)) return NaN;
            // Untouched bounds keep sub-second precision. During a repeated hour preserve the chosen side.
            if (Number.isFinite(previous) && local === Date.parse(display(previous) + "Z")) return previous;
            const preferred = zoneAt(previous);
            for (const shift of [preferred, offset, after]) {
                if (zoneAt(local - shift) === shift) return local - shift;
            }
            return NaN;
        }
        return { display, parse };
    }
    if (typeof document === "undefined") {
        module.exports = { clock };
        return;
    }

    const editor = document.getElementById("coverage-editor");
    const { day, through, offset, transition, after } = editor.dataset;
    const time = clock(Number(offset), Number(transition), Number(after));
    const fields = [...editor.querySelectorAll("input")];
    const output = editor.querySelector("[data-coverage-duration]");
    let low, high, start, end;
    function value() {
        const valid = start >= low && end <= high && end - start >= 1000;
        const pending = valid && window.dttCountdown?.overlaps?.(start, end);
        output.classList.toggle("text-danger", !valid || Boolean(pending));
        output.textContent = !valid ? "Stay inside the gap and choose at least one second."
            : pending ? "Save or discard the overlapping countdown first."
            : window.dttDuration(Math.floor((end - start) / 1000));
        return valid && !pending ? { date: day, start, end } : null;
    }
    function update(from, to, render = true) {
        start = from;
        end = to;
        if (render) {
            fields[0].value = time.display(start);
            fields[1].value = time.display(end);
        }
        for (const button of editor.querySelectorAll("[data-length]")) {
            button.disabled = !(start >= low && start + Number(button.dataset.length) * 60000 <= high);
        }
        editor.dispatchEvent(new Event("coverage-change", { bubbles: true }));
        value();
    }
    fields.forEach(field => field.addEventListener("input", () => {
        update(time.parse(fields[0].value, start), time.parse(fields[1].value, end), false);
    }));
    editor.addEventListener("click", event => {
        const button = event.target.closest("button");
        if (!button) return;
        if (button.hasAttribute("data-full-gap")) update(low, high);
        if (button.dataset.length) update(start, start + Number(button.dataset.length) * 60000);
        if (button.dataset.shift) {
            const by = Number(button.dataset.shift) * 60000;
            const clamp = n => Math.min(high, Math.max(low, n));
            const a = Number.isFinite(start) ? start : low;
            const b = Number.isFinite(end) ? end : high;
            if (button.parentElement.contains(fields[0])) update(clamp(a + by), b);
            else update(a, clamp(b + by));
        }
    });
    function saved(interval, result) {
        const next = new URL(location.href);
        next.searchParams.set("date", day);
        next.searchParams.set("addedInterval", [result.entryId, interval.start, result.seconds].join(","));
        next.hash = "";
        location.assign(next);
    }
    document.querySelectorAll("[data-gap-start]").forEach(target => target.addEventListener("click", event => {
        if (event.target.closest("[data-adjust]")) return;
        low = Number(target.dataset.gapStart);
        high = Math.min(Number(target.dataset.gapEnd), Number(through));
        editor.querySelector("[data-available-range]").textContent =
            time.display(low).replace("T", " ") + " – " + time.display(high).replace("T", " ");
        update(low, high);
        window.dttTopicFinder.openInterval({ editor, value, saved });
    }));
    const url = new URL(location.href);
    const added = url.searchParams.get("addedInterval");
    if (added && /^\d+,\d+,\d+$/.test(added)) {
        const [id, from, seconds] = added.split(",");
        const row = [...document.querySelectorAll("[data-coverage-id]")].find(item =>
            item.dataset.coverageId === id && +item.dataset.timeStart <= +from && +from < +item.dataset.timeEnd);
        if (row) {
            row.classList.add("table-success");
            const result = document.getElementById("coverage-result");
            result.textContent = window.dttDuration(Number(seconds)) + " added · " + row.querySelector("a").textContent;
            result.hidden = false;
            row.scrollIntoView({ block: "nearest" });
        }
        url.searchParams.delete("addedInterval");
        history.replaceState(history.state, "", url);
    }
})();
