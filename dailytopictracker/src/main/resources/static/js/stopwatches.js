(() => {
    const panel = document.getElementById("dtt-stopwatches");
    if (!panel || window.dttStopwatches) return;
    const endpoint = panel.dataset.url;
    const list = panel.querySelector("[data-stopwatch-list]");
    const message = panel.querySelector("[data-stopwatch-message]");
    const cellButton = document.querySelector("[data-cell-stopwatch]");
    const editorButton = document.querySelector("[data-entry-stopwatch]");
    const channel = typeof BroadcastChannel === "function" ? new BroadcastChannel("dtt-entry-timers:" + endpoint) : null;
    const options = document.querySelector("[data-timer-options]");
    const passive = options?.querySelector("[data-timer-keep-idle]");
    const parallel = options?.querySelector("[data-stopwatch-parallel]");
    const sound = options?.querySelector("[data-stopwatch-sound]");
    const preference = "dtt.timer-mode." + panel.dataset.scope + ".";
    const local = new Map();
    let countdown;

    function setting(checkbox, prefix, value) {
        checkbox?.addEventListener("change", () => {
            const id = entry?.topicId ?? editorButton?.dataset.topicId;
            if (!id) return;
            const key = preference + prefix + id;
            local.set(key, checkbox.checked);
            try {
                if (checkbox.checked) localStorage.setItem(key, value);
                else localStorage.removeItem(key);
            } catch { /* Page-only setting. */ }
        });
        return id => {
            if (!id) return false;
            const key = preference + prefix + id;
            try { return localStorage.getItem(key) === value; }
            catch { return local.get(key) ?? false; }
        };
    }
    const keepIdle = setting(passive, "", "idle");
    const recordAlongside = setting(parallel, "parallel.", "on");
    // Display-only and parallel credit are mutually exclusive.
    for (const [choice, other] of [[parallel, passive], [passive, parallel]]) {
        choice?.addEventListener("change", () => {
            if (choice.checked && other?.checked) {
                other.checked = false;
                other.dispatchEvent(new Event("change"));
            }
        });
    }
    const withSound = setting(sound, "sound.", "on");

    let running = [];
    let entry;
    let busy = false;
    let refreshVersion = 0;

    const format = seconds => [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, seconds % 60]
        .map(part => String(part).padStart(2, "0")).join(":");
    window.dttDuration = format;

    function controls() {
        const selected = entry ?? editorButton?.dataset;
        if (options) {
            options.hidden = !selected?.topicId;
            const timer = running.find(item => String(item.entryId) === String(selected?.entryId))
                ?? (countdown && String(countdown.id) === String(selected?.entryId) ? countdown : null);
            if (sound) {
                sound.checked = withSound(selected?.topicId);
                sound.disabled = busy || Boolean(timer?.entryId);
            }
            passive.disabled = busy || Boolean(timer);
            passive.checked = timer ? Boolean(timer.keepIdle && !timer.parallel) : keepIdle(selected?.topicId);
            if (parallel) {
                parallel.disabled = busy || Boolean(timer);
                parallel.checked = timer ? Boolean(timer.parallel) : recordAlongside(selected?.topicId);
            }
        }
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

    function play(timer) {
        void window.dttCountdown?.playWatch(timer).then(ok => {
            if (!ok && running.some(item => item.runId === timer.runId)) feedback(panel.dataset.failed);
        });
    }

    function render() {
        const player = window.dttCountdown;
        if (player?.audibleWatch && !running.some(timer => timer.runId === player.audibleWatch)) {
            player.muteWatch();
        }
        panel.hidden = !running.length;
        panel.querySelector("[data-stopwatch-count]").textContent = "(" + running.length + ")";
        list.replaceChildren(...running.map(timer => {
            const row = document.createElement("li");
            row.className = "d-flex align-items-center justify-content-between gap-2 mb-1";
            const name = document.createElement("span");
            name.className = "text-break";
            name.textContent = timer.topicName;
            if (timer.keepIdle) {
                const label = document.createElement("small");
                label.className = "d-block text-body-secondary";
                label.textContent = timer.parallel ? panel.dataset.parallel : panel.dataset.passive;
                name.append(label);
            }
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
            row.append(name, time);
            if (player?.soundEnabled) {
                const audio = document.createElement("button");
                audio.type = "button";
                audio.className = "btn btn-sm btn-outline-secondary";
                audio.disabled = busy;
                const active = player.audibleWatch === timer.runId;
                audio.textContent = active ? panel.dataset.mute : panel.dataset.play;
                audio.setAttribute("aria-label", audio.textContent + " · " + timer.topicName);
                audio.addEventListener("click", () => active ? player.muteWatch() : play(timer));
                row.append(audio);
            }
            row.append(stop);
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

    async function change(entryId, timer, topicId) {
        if (busy || !entryId) return;
        busy = true;
        render();
        try {
            const alongside = recordAlongside(topicId) && !keepIdle(topicId);
            if (!timer && !alongside && window.dttCountdown && !await window.dttCountdown.beforeStopwatch()) {
                feedback("Stop or pause the active countdown first.");
                return;
            }
            const runId = timer?.runId ?? crypto.randomUUID?.() ?? uuid();
            const response = await window.dttSession.write(endpoint + "/stopwatch" + (timer ? "/" + timer.runId : ""), {
                method: timer ? "DELETE" : "POST",
                headers: { "Content-Type": "application/json" },
                body: timer ? undefined : JSON.stringify({ entryId: Number(entryId), keepIdle: keepIdle(topicId), parallel: alongside, runId })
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
                if (result.runId === runId && sound && withSound(result.topicId)) play(result);
            }
            feedback((timer ? "Stopwatch stopped." : "Stopwatch started.") +
                ((timer ?? result).parallel ? " " + panel.dataset.parallel : (timer ?? result).keepIdle ? " " + panel.dataset.passive : ""));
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
        if (target) void change(target.entryId, running.find(timer => String(timer.entryId) === String(target.entryId)), target.topicId);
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

    document.addEventListener("dtt-watch-sound", render);
    document.addEventListener("entry-split-saved", refreshEditor);
    document.addEventListener("idle-time-saved", refreshEditor);
    document.addEventListener("stopwatch-saved", refreshEditor);
    document.addEventListener("countdown-saved", refreshEditor);
    cellButton?.addEventListener("click", () => toggle(entry));
    editorButton?.addEventListener("click", () => toggle(editorButton.dataset));
    if (channel) channel.onmessage = refresh;
    window.addEventListener("focus", refresh);
    setInterval(clock, 1000);
    // A phone can start or stop a run even when this list was empty.
    setInterval(() => { if ((!document.hidden || window.dttCountdown?.audibleWatch) && !busy) void refresh(); }, 10000);
    window.addEventListener("storage", event => { if (event.key?.startsWith(preference)) controls(); });
    window.dttStopwatches = {
        keepIdle,
        hasRun(id) { return running.some(item => item.runId === id); },
        setEntry(value) { entry = value; controls(); },
        setCountdown(value) {
            if (value === countdown) return;
            countdown = value;
            controls();
        }
    };
    void refresh();
})();
