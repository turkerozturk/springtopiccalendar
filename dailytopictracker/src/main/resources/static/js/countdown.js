(() => {
    const widget = document.getElementById("dtt-countdown");
    if (!widget || window.dttCountdown) return;

    const modal = document.getElementById("statusModal");
    const key = "dtt.countdown." + widget.dataset.scope;
    const defaultSeconds = Number(widget.dataset.defaultSeconds);
    let storageAvailable = true;
    let state = readState();
    let currentEntry;
    let audio;
    let ringing;
    let pendingAlarm;
    let cue;
    let loadedClip;
    let audioFailed = false;
    const alarmEnabled = widget.dataset.alarmEnabled === "true";
    const alarmSeconds = Number(widget.dataset.alarmSeconds);
    const alarmGap = Number(widget.dataset.alarmGapSeconds);
    const defaultClip = "default.wav";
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
            : errorMessage || (timer.phase === "finished" ? (audioFailed ? "Time is up. Could not play the alarm sound." : "Time is up.")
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
        sound.hidden = !alarmEnabled || !timer || timer.phase === "stopped" ||
            (!audioFailed && audio?.state === "running");
        actions.querySelector("[data-countdown-silence]").hidden = !(ringing || pendingAlarm || cue) || !timer;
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
        pendingAlarm = null;
        stopCue();
        audioFailed = false;
        if (ringing) {
            ringing.stop();
            ringing = null;
        }
        render();
    }

    function stopCue() {
        if (!cue) return;
        cue.abort.abort();
        if (cue.source) cue.source.stop();
        cue = null;
    }

    async function playCue(timer, phase) {
        stopCue();
        const request = { abort: new AbortController(), phase };
        cue = request;
        render();
        try {
            const url = widget.dataset.timerMessageUrl + encodeURIComponent(timer.topicId) + "/" + phase;
            const response = await fetch(url, { signal: request.abort.signal });
            if (response.status === 204) return false;
            if (!response.ok || !response.headers.get("Content-Type")?.startsWith("audio/")) {
                throw new Error("Countdown message audio unavailable");
            }
            const clip = await audio.decodeAudioData(await response.arrayBuffer());
            if (cue !== request || state?.runId !== timer.runId) return false;
            const source = audio.createBufferSource();
            request.source = source;
            source.buffer = clip;
            source.connect(audio.destination);
            source.onended = () => {
                source.disconnect();
                if (cue === request) cue = null;
                render();
            };
            source.start();
            return true;
        } catch {
            if (phase !== "END" && !request.abort.signal.aborted) {
                errorMessage = "Could not play a countdown message.";
            }
            return false;
        } finally {
            if (cue === request && !request.source) cue = null;
            render();
        }
    }

    function loadClip(key) {
        const name = key || defaultClip;
        if (loadedClip?.name === name) return loadedClip.buffer;

        async function decode(filename) {
            const response = await fetch(widget.dataset.alarmClipUrl + encodeURIComponent(filename));
            if (!response.ok) throw new Error("Alarm sound unavailable");
            return audio.decodeAudioData(await response.arrayBuffer());
        }

        const buffer = decode(name).catch(error => {
            if (name === defaultClip) throw error;
            return decode(defaultClip);
        });
        loadedClip = { name, buffer };
        buffer.catch(() => {
            if (loadedClip?.buffer === buffer) loadedClip = null;
        });
        return buffer;
    }

    async function alarm() {
        if (!alarmEnabled || audio?.state !== "running" || ringing || pendingAlarm || cue?.source && cue.phase === "END") return;

        const run = { id: state.runId };
        pendingAlarm = run;
        audioFailed = false;
        render();
        try {
            if (await playCue(state, "END")) return;
            if (pendingAlarm !== run || state?.runId !== run.id) return;
            const clip = await loadClip(state.alarmSound);
            if (pendingAlarm !== run || state?.runId !== run.id) return;

            let buffer = clip;
            if (alarmGap > 0 && clip.duration < alarmSeconds) {
                // Silence is part of the loop, so background tab timers cannot stretch the gap.
                const length = clip.length + Math.round(alarmGap * clip.sampleRate);
                buffer = audio.createBuffer(clip.numberOfChannels, length, clip.sampleRate);
                for (let channel = 0; channel < clip.numberOfChannels; channel++) {
                    buffer.copyToChannel(clip.getChannelData(channel), channel);
                }
            }
            const source = audio.createBufferSource();
            source.buffer = buffer;
            source.loop = true;
            source.connect(audio.destination);
            source.onended = () => {
                source.disconnect();
                if (ringing === source) ringing = null;
                render();
            };
            const start = audio.currentTime;
            source.start(start);
            source.stop(start + alarmSeconds);
            ringing = source;
        } catch {
            if (pendingAlarm === run) audioFailed = true;
        } finally {
            if (pendingAlarm === run) pendingAlarm = null;
            render();
        }
    }

    async function enableSound(replay = false) {
        const Audio = window.AudioContext || window.webkitAudioContext;
        if (!alarmEnabled || !Audio) return;
        try {
            audio ??= new Audio();
            await audio.resume();
            if (replay && state?.phase === "finished") {
                void alarm();
            } else if (state?.phase === "running" || state?.phase === "paused") {
                // Fetch and decode before the countdown expires where possible.
                void loadClip(state.alarmSound).catch(() => {});
            }
        } catch {
            // The visual alarm is still available.
        }
        render();
    }

    function halfway() {
        if (!alarmEnabled || audio?.state !== "running" || state.midpointPlayed ||
            remaining(state) > state.durationMs / 2) return;
        const stored = readState();
        if (storageAvailable && (stored?.runId !== state.runId || stored?.phase !== "running")) return;
        if (stored?.midpointPlayed) {
            state = stored;
            return;
        }
        storeState({ ...state, midpointPlayed: true });
        void playCue(state, "DURING");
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
            stopCue();
            void alarm();
        } else if (state) {
            if (state.phase === "running") halfway();
            render();
        }
    }

    function toggle() {
        if (!state && currentEntry) {
            const audioReady = enableSound();
            const durationMs = (currentEntry.countdownSeconds ?? defaultSeconds) * 1000;
            storeState({ ...currentEntry, runId: runId(), durationMs, remainingMs: durationMs,
                deadline: Date.now() + durationMs, phase: "running" });
            const timer = state;
            void audioReady.then(() => {
                if (state === timer && audio?.state === "running") void playCue(timer, "START");
            });
        } else if (state?.phase === "running") {
            const left = remaining(state);
            if (!left) {
                tick();
                return;
            }
            stopCue();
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
                stopCue();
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
        else {
            if (["paused", "stopped", "finished"].includes(state?.phase)) stopCue();
            render();
        }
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
