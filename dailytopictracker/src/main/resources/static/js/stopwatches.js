(() => {
    const panel = document.getElementById("dtt-stopwatches");
    if (!panel || window.dttStopwatches) return;
    const endpoint = panel.dataset.url;
    const list = panel.querySelector("[data-stopwatch-list]");
    const message = panel.querySelector("[data-stopwatch-message]");
    const cellButton = document.querySelector("[data-cell-stopwatch]");
    const editorButton = document.querySelector("[data-entry-stopwatch]");
    const channel = typeof BroadcastChannel === "function" ? new BroadcastChannel("dtt-entry-timers:" + endpoint) : null;
    let running = [];
    let entry;
    let busy = false;
    let refreshVersion = 0;

    const format = seconds => [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
        .map(part => String(part).padStart(2, "0")).join(":");
    window.dttDuration = format;

    function controls() {
        for (const [button, target] of [[cellButton, entry], [editorButton, editorButton?.dataset]]) {
            if (!button) continue;
            button.hidden = !target;
            const timer = running.find(timer => String(timer.entryId) === String(target?.entryId));
            button.disabled = busy;
            button.textContent = timer ? "Stop stopwatch" : "Start stopwatch";
        }
    }

    function clock() {
        for (const node of list.querySelectorAll("[data-started-at]")) {
            node.textContent = format(Math.max(0, Math.floor((Date.now() - Number(node.dataset.startedAt)) / 1000)));
        }
    }

    function render() {
        panel.hidden = !running.length;
        panel.querySelector("[data-stopwatch-count]").textContent = "(" + running.length + ")";
        list.replaceChildren(...running.map(timer => {
            const row = document.createElement("li");
            row.className = "d-flex align-items-center justify-content-between gap-2 mb-1";
            const name = document.createElement("span");
            name.className = "text-break";
            name.textContent = timer.topicName;
            const time = document.createElement("span");
            time.className = "font-monospace";
            time.dataset.startedAt = timer.startedAt;
            const stop = document.createElement("button");
            stop.type = "button";
            stop.className = "btn btn-sm btn-outline-primary";
            stop.textContent = "Stop";
            stop.disabled = busy;
            stop.setAttribute("aria-label", "Stop stopwatch for " + timer.topicName);
            stop.addEventListener("click", () => void change(timer.entryId, timer));
            row.append(name, time, stop);
            return row;
        }));
        clock();
        controls();
    }

    async function refresh() {
        const version = ++refreshVersion;
        try {
            const response = await fetch(endpoint, { cache: "no-store", redirect: "manual" });
            if (!response.ok) return;
            const values = await response.json();
            if (version !== refreshVersion) return;
            running = values;
            render();
        } catch {
            // A disconnected page keeps displaying the last known timers.
        }
    }

    function feedback(text) {
        message.textContent = text;
        document.dispatchEvent(new CustomEvent("stopwatch-feedback", { detail: text }));
        if (editorButton) {
            const target = document.querySelector("[data-entry-stopwatch-message]");
            if (target) target.textContent = text;
        }
    }

    async function change(entryId, timer) {
        if (busy || !entryId) return;
        busy = true;
        render();
        try {
            if (!timer && window.dttCountdown && !await window.dttCountdown.beforeStopwatch()) {
                feedback("Stop or pause the active countdown first.");
                return;
            }
            const response = await window.dttSession.write(endpoint + "/stopwatch" + (timer ? "/" + timer.runId : ""), {
                method: timer ? "DELETE" : "POST",
                headers: { "Content-Type": "application/json" },
                body: timer ? undefined : JSON.stringify({ entryId: Number(entryId), runId: crypto.randomUUID?.() ?? uuid() })
            });
            if (response.status === 409) {
                feedback("A countdown or a stopwatch for this topic is already active, or the entry was removed.");
                await refresh();
                return;
            }
            if (!response.ok) throw new Error();
            const result = await response.json();
            ++refreshVersion;
            if (timer) {
                running = running.filter(value => value.runId !== timer.runId);
                document.dispatchEvent(new CustomEvent("stopwatch-saved", { detail: result }));
            } else {
                running = [...running.filter(value => value.runId !== result.runId), result];
            }
            feedback(timer ? "Stopwatch stopped." : "Stopwatch started.");
            channel?.postMessage("refresh");
            document.dispatchEvent(new Event("dtt-timer-changed"));
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error);
            feedback("Could not confirm the stopwatch change. Try again.");
        } finally {
            busy = false;
            render();
        }
    }

    function uuid() {
        const bytes = crypto.getRandomValues(new Uint8Array(16));
        bytes[6] = bytes[6] & 15 | 64;
        bytes[8] = bytes[8] & 63 | 128;
        const s = [...bytes].map(value => value.toString(16).padStart(2, "0")).join("");
        return [s.slice(0, 8), s.slice(8, 12), s.slice(12, 16), s.slice(16, 20), s.slice(20)].join("-");
    }

    function toggle(target) {
        if (target) void change(target.entryId, running.find(timer => String(timer.entryId) === String(target.entryId)));
    }

    function refreshEditor({ detail }) {
        if (String(detail.entryId) !== editorButton?.dataset.entryId) return;
        const fields = editorButton.form.elements;
        for (const [value, original] of [["durationSeconds", "durationOriginal"], ["durationCount", "durationCountOriginal"]]) {
            if (fields[value] && fields[value].value === fields[original].value) {
                fields[value].value = fields[original].value = detail[value] ?? "";
            }
        }
    }

    document.addEventListener("stopwatch-saved", refreshEditor);
    document.addEventListener("countdown-saved", refreshEditor);
    cellButton?.addEventListener("click", () => toggle(entry));
    editorButton?.addEventListener("click", () => toggle(editorButton.dataset));
    if (channel) channel.onmessage = refresh;
    window.addEventListener("focus", refresh);
    setInterval(clock, 1000);
    window.dttStopwatches = { setEntry(value) { entry = value; controls(); } };
    void refresh();
})();
