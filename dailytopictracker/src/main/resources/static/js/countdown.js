(() => {
    const widget = document.getElementById("dtt-countdown");
    if (!widget) return;

    const modal = document.getElementById("statusModal");
    const key = "dtt.countdown." + widget.dataset.scope;
    const defaultSeconds = Number(widget.dataset.defaultSeconds);
    let storageAvailable = true;
    let state = readState();
    let currentEntry;
    let audio;
    let ringing;
    const alarmEnabled = widget.dataset.alarmEnabled === "true";
    const alarmSeconds = Number(widget.dataset.alarmSeconds);
    let saving = false;
    let errorMessage = "";

    function readState() {
        try {
            const value = JSON.parse(localStorage.getItem(key));
            return value?.runId && ["running", "paused", "stopped", "finished"].includes(value.phase) ? value : null;
        } catch {
            storageAvailable = false;
            return null;
        }
    }

    function storeState(value) {
        state = value;
        errorMessage = "";
        if (!value) silence();
        try {
            if (value) localStorage.setItem(key, JSON.stringify(value));
            else localStorage.removeItem(key);
        } catch {
            storageAvailable = false;
        }
        render();
    }

    function runId() {
        const bytes = crypto.getRandomValues(new Uint8Array(16));
        bytes[6] = (bytes[6] & 15) | 64;
        bytes[8] = (bytes[8] & 63) | 128;
        const hex = [...bytes].map(value => value.toString(16).padStart(2, "0")).join("");
        return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join("-");
    }

    function remaining(timer) {
        return timer.phase === "running"
            ? Math.max(0, Math.min(timer.remainingMs, timer.deadline - Date.now())) : timer.remainingMs;
    }

    function elapsed(timer) {
        return Math.floor((timer.durationMs - remaining(timer)) / 1000);
    }

    function displayTime(ms) {
        const seconds = Math.ceil(ms / 1000);
        return String(Math.floor(seconds / 60)).padStart(2, "0") + ":" + String(seconds % 60).padStart(2, "0");
    }

    function setText(node, text) {
        if (node.textContent !== text) node.textContent = text;
    }

    function renderControls(root, timer, entry) {
        if (!root) return;

        const toggle = root.querySelector("[data-countdown-toggle]");
        const actions = root.querySelector("[data-countdown-actions]");
        const otherEntry = Boolean(entry && state && !timer);
        const result = timer && (timer.phase === "stopped" || timer.phase === "finished");
        const seconds = entry?.countdownSeconds ?? defaultSeconds;
        const left = displayTime(timer ? remaining(timer) : seconds * 1000);
        const verb = { running: "Pause", paused: "Resume", stopped: "", finished: "" }[timer?.phase] ?? "Start";
        toggle.hidden = !timer && !entry;
        toggle.disabled = otherEntry || Boolean(result) || saving;
        setText(toggle, [verb, left].filter(Boolean).join(" "));

        const status = actions.querySelector("[data-countdown-status]");
        const text = !timer ? (otherEntry ? "Another entry's timer is active. Close this dialog to manage it." : "")
            : errorMessage || (timer.phase === "finished" ? "Time is up."
                : result ? "Stopped at " + displayTime(elapsed(timer) * 1000) + "." : "");
        actions.hidden = !timer && !otherEntry;
        status.hidden = !text;
        setText(status, text);
        const stop = actions.querySelector("[data-countdown-stop]");
        const reset = actions.querySelector("[data-countdown-reset]");
        const save = actions.querySelector("[data-countdown-save]");
        const sound = actions.querySelector("[data-countdown-sound]");
        stop.hidden = !timer || Boolean(result);
        reset.hidden = !timer;
        save.hidden = !result || elapsed(timer) < 1;
        sound.hidden = !alarmEnabled || !timer || timer.phase === "stopped" || audio?.state === "running";
        actions.querySelector("[data-countdown-silence]").hidden = !ringing || !timer;
        stop.disabled = reset.disabled = save.disabled = saving;
        setText(reset, result ? "Discard" : "Reset");
    }

    function render() {
        widget.hidden = !state;
        if (state) {
            setText(widget.querySelector("[data-countdown-topic]"), state.title);
            const date = widget.querySelector("[data-countdown-date]");
            date.dateTime = state.localDate;
            setText(date, state.localDate);
            renderControls(widget, state);
        }
        const matched = state && currentEntry && String(currentEntry.id) === String(state.id) ? state : null;
        renderControls(modal, matched, currentEntry);
    }

    function silence() {
        if (ringing) {
            ringing.stop();
            ringing = null;
        }
        render();
    }

    function alarm() {
        if (!alarmEnabled || audio?.state !== "running" || ringing) return;
        const now = audio.currentTime;
        const oscillator = audio.createOscillator();
        const gain = audio.createGain();
        oscillator.connect(gain).connect(audio.destination);

        // Three short notes repeat each second. Scheduling on the audio clock keeps the cutoff exact.
        for (let second = 0; second < alarmSeconds; second++) {
            for (const [offset, pitch] of [[0, 740], [.23, 880], [.46, 988]]) {
                const start = now + second + offset;
                oscillator.frequency.setValueAtTime(pitch, start);
                gain.gain.setValueAtTime(.001, start);
                gain.gain.exponentialRampToValueAtTime(.28, start + .03);
                gain.gain.exponentialRampToValueAtTime(.001, start + .21);
            }
        }
        ringing = oscillator;
        oscillator.onended = () => {
            oscillator.disconnect();
            gain.disconnect();
            if (ringing === oscillator) ringing = null;
            render();
        };
        oscillator.start(now);
        oscillator.stop(now + alarmSeconds);
        render();
    }

    async function enableSound(replay = false) {
        const Audio = window.AudioContext || window.webkitAudioContext;
        if (!alarmEnabled || !Audio) return;
        try {
            audio ??= new Audio();
            await audio.resume();
            if (replay && state?.phase === "finished") alarm();
        } catch {
            // The visual alarm is still available.
        }
        render();
    }

    function tick() {
        if (state?.phase === "running" && remaining(state) === 0) {
            // A tab that already observed expiry has stored the result for the other tabs.
            const stored = readState();
            if (storageAvailable && (!stored || stored.runId !== state.runId || stored.phase !== "running")) {
                state = stored;
                render();
                return;
            }
            storeState({ ...state, phase: "finished", remainingMs: 0, deadline: null });
            alarm();
        } else if (state) {
            render();
        }
    }

    function toggle() {
        if (!state && currentEntry) {
            void enableSound();
            const durationMs = (currentEntry.countdownSeconds ?? defaultSeconds) * 1000;
            storeState({ ...currentEntry, runId: runId(), durationMs, remainingMs: durationMs,
                deadline: Date.now() + durationMs, phase: "running" });
        } else if (state?.phase === "running") {
            const left = remaining(state);
            if (!left) {
                tick();
                return;
            }
            storeState({ ...state, remainingMs: left, deadline: null, phase: "paused" });
        } else if (state?.phase === "paused") {
            void enableSound();
            storeState({ ...state, deadline: Date.now() + state.remainingMs, phase: "running" });
        }
    }

    async function saveTime() {
        const timer = state;
        const seconds = timer ? elapsed(timer) : 0;
        if (saving || seconds < 1 || !["stopped", "finished"].includes(timer.phase)) return;
        const check = new CustomEvent("countdown-before-save", { cancelable: true, detail: { id: timer.id } });
        if (!document.dispatchEvent(check)) return;

        saving = true;
        errorMessage = "";
        render();
        try {
            const response = await fetch(widget.dataset.cellUrl + "/" + timer.id + "/countdown", {
                method: "POST",
                headers: { "Content-Type": "application/json", [widget.dataset.csrfHeader]: widget.dataset.csrfToken },
                body: JSON.stringify({ runId: timer.runId, topicId: timer.topicId, localDate: timer.localDate, seconds })
            });
            if (!response.ok) {
                errorMessage = response.status === 404 || response.status === 409
                    ? "This entry was moved or removed. The note was not changed." : "Could not save the time. Try again.";
                return;
            }

            const result = await response.json();
            document.dispatchEvent(new CustomEvent("countdown-saved", { detail: result }));
            if (state?.runId === timer.runId) storeState(null);
        } catch {
            errorMessage = "Could not confirm the save. Try again.";
        } finally {
            saving = false;
            document.dispatchEvent(new Event("countdown-save-finished"));
            render();
        }
    }

    for (const root of [widget, modal]) {
        if (!root) continue;
        root.querySelector("[data-countdown-toggle]").addEventListener("click", toggle);
        root.querySelector("[data-countdown-stop]").addEventListener("click", () => {
            tick();
            if (state?.phase === "running" || state?.phase === "paused") {
                storeState({ ...state, phase: "stopped", remainingMs: remaining(state), deadline: null });
            }
        });
        root.querySelector("[data-countdown-reset]").addEventListener("click", () => storeState(null));
        root.querySelector("[data-countdown-save]").addEventListener("click", saveTime);
        root.querySelector("[data-countdown-sound]").addEventListener("click", () => void enableSound(true));
        root.querySelector("[data-countdown-silence]").addEventListener("click", silence);
    }

    window.dttCountdown = {
        setEntry(entry) {
            currentEntry = entry;
            render();
        }
    };

    window.addEventListener("storage", event => {
        if (event.key !== key) return;
        const previousRun = state?.runId;
        state = readState();
        errorMessage = "";
        if (state?.runId !== previousRun) silence();
        else render();
    });
    window.addEventListener("pageshow", event => {
        if (event.persisted && storageAvailable) state = readState();
        tick();
    });
    document.addEventListener("visibilitychange", tick);
    document.addEventListener("pointerdown", () => {
        if (state?.phase === "running" && audio?.state !== "running") void enableSound();
    });
    setInterval(tick, 250);
    render();
})();
