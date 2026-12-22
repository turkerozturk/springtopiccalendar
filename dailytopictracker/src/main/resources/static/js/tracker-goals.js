(() => {
    // A shared goal can be reached by changing just one of many rows.
    function byTopic(marks) {
        const priority = { OVER: 3, AT_LIMIT: 2, MET: 1, KEPT: 1, OPEN: 0, MISSED: 0 };
        const topics = new Map();
        for (const mark of marks) {
            for (const id of mark.topics) {
                const key = String(id);
                const item = topics.get(key) || { top: mark, titles: [], pending: false };
                if (priority[mark.state] === 0) item.pending = true;
                if (priority[mark.state] > priority[item.top.state]) item.top = mark;
                item.titles.push(mark.title);
                topics.set(key, item);
            }
        }
        for (const [key, item] of topics) {
            if (priority[item.top.state] === 0) topics.delete(key);
            else item.state = item.pending && priority[item.top.state] === 1 ? "PARTIAL" : item.top.state;
        }
        return topics;
    }

    if (typeof document === "undefined") {
        module.exports = { byTopic };
        return;
    }
    const link = document.getElementById("tracker-goals");
    if (!link) return;
    const summary = link.querySelector("span");
    const symbols = { OVER: "!", AT_LIMIT: "\u2161", PARTIAL: "\u25d0", MET: "\u2713", KEPT: "\u2713" };
    let topics = new Map();
    function paint(root) {
        for (const mark of root.querySelectorAll("[data-goal-topic]")) {
            const match = topics.get(mark.dataset.goalTopic);
            mark.hidden = !match;
            if (!match) {
                mark.removeAttribute("href");
                mark.removeAttribute("aria-label");
                mark.removeAttribute("title");
                delete mark.dataset.goalState;
                mark.textContent = "";
                continue;
            }
            mark.dataset.goalState = match.state;
            mark.textContent = symbols[match.state];
            mark.title = match.titles.join("\n");
            mark.setAttribute("aria-label", mark.title);
            if (mark.tagName === "A") mark.href = link.href + "#goal-" + match.top.id;
        }
    }
    let request, timer;
    async function refresh() {
        request?.abort();
        const current = request = new AbortController();
        try {
            const response = await fetch(link.dataset.report, { cache: "no-store", signal: current.signal });
            if (!response.ok) throw new Error();
            const data = await response.json();
            if (current !== request) return;
            topics = byTopic(data.marks);
            summary.textContent = data.total ? " \u00b7 " + data.earned + "/" + data.total
                + (data.over ? " \u00b7 " + data.over + " over" : "") : "";
            paint(document);
        } catch {
            if (current !== request) return;
            topics.clear();
            paint(document);
            summary.textContent = " \u00b7 unavailable";
        }
    }
    function schedule() {
        clearTimeout(timer);
        timer = setTimeout(refresh, 100);
    }
    for (const event of ["tracker-status-updated", "day-tracker-entry-updated", "stopwatch-saved",
        "entry-split-saved", "idle-time-saved", "countdown-saved", "dtt-topic-tags-saved", "tracker-scope-changed"]) {
        document.addEventListener(event, schedule);
    }
    const list = document.getElementById("day-tracker-list");
    if (list) {
        new MutationObserver(() => paint(list)).observe(list, { childList: true });
    }
    window.addEventListener("pageshow", event => { if (event.persisted) schedule(); });
    document.addEventListener("visibilitychange", () => { if (!document.hidden) schedule(); });
    refresh();
})();
