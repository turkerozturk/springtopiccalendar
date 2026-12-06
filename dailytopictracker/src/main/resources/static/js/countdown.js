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
    let runningSequence;
    let runningClips;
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
        if (!value) {
            runningClips = null;
            silence();
        }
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
        actions.querySelector("[data-countdown-silence]").hidden = !(ringing || pendingAlarm || cue || runningSequence) || !timer;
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
        pendingAlarm?.abort.abort();
        pendingAlarm = null;
        stopSequence();
        stopCue();
        audioFailed = false;
        if (ringing) {
            ringing.stop();
            ringing = null;
        }
        render();
    }

    function stopSequence() {
        runningSequence?.abort.abort();
        runningSequence = null;
        if (!cue || cue.phase === "END") return state?.cueOffset ?? 0;
        const offset = cue.offset + Math.max(0, audio.currentTime - cue.startedAt);
        stopCue();
        return offset;
    }

    function stopCue() {
        if (!cue) return;
        const stopped = cue;
        cue = null;
        stopped.source.stop();
    }

    async function loadCue(timer, phase, signal) {
        const url = widget.dataset.timerMessageUrl + encodeURIComponent(timer.topicId) + "/" + phase;
        try {
            const response = await fetch(url, { signal });
            if (response.status === 204) return {};
            if (response.status === 202) return { warning: "A spoken countdown message is still being prepared." };
            if (!response.ok || !response.headers.get("Content-Type")?.startsWith("audio/")) {
                throw new Error("Countdown message audio unavailable");
            }
            const buffer = await audio.decodeAudioData(await response.arrayBuffer());
            return { buffer, loop: response.headers.get("X-Countdown-Loop") === "true" };
        } catch {
            return signal.aborted ? {} : { warning: "Could not play a countdown message." };
        }
    }

    async function loadRunningCue(timer, phase, signal) {
        if (runningClips?.runId !== timer.runId) runningClips = { runId: timer.runId };
        const clips = runningClips;
        if (clips[phase]) return clips[phase];
        const clip = await loadCue(timer, phase, signal);
        // Keep the selected music track across pause and resume.
        if (!signal.aborted && clip.buffer) clips[phase] = clip;
        return clip;
    }

    function startCue(clip, phase, offset = 0) {
        if (!clip.buffer || clip.buffer.duration <= 0 || (!clip.loop && offset >= clip.buffer.duration)) return null;
        const source = audio.createBufferSource();
        source.buffer = clip.buffer;
        source.loop = clip.loop;
        source.connect(audio.destination);
        const playing = { source, phase, offset, startedAt: audio.currentTime };
        playing.ended = new Promise(resolve => {
            source.onended = () => {
                source.disconnect();
                if (cue === playing) cue = null;
                resolve();
                render();
            };
        });
        source.start(0, clip.loop ? offset % clip.buffer.duration : offset);
        cue = playing;
        render();
        return playing;
    }

    async function playRunning() {
        const timer = state;
        if (timer?.phase !== "running" || remaining(timer) === 0 || audio?.state !== "running" || runningSequence) return;
        const stage = timer.cueStage ?? (timer.midpointPlayed ? "DONE" : "START");
        if (stage === "DONE") return;
        const sequence = { abort: new AbortController() };
        runningSequence = sequence;
        const signal = sequence.abort.signal;
        const current = () => runningSequence === sequence && state?.runId === timer.runId &&
            state.phase === "running" && remaining(state) > 0;

        let warning;
        try {
            // Decode the next sound while the opening sound plays, so there is no gap for a ready clip.
            const next = loadRunningCue(timer, "DURING", signal);
            if (stage === "START") {
                const opening = await loadRunningCue(timer, "START", signal);
                if (!current()) return;
                warning = opening.warning;
                await startCue(opening, "START", timer.cueOffset)?.ended;
                if (!current()) return;
                if (runningClips?.runId === timer.runId) delete runningClips.START;
                storeState({ ...state, cueStage: "DURING", cueOffset: 0 });
                if (warning) {
                    errorMessage = warning;
                    render();
                }
            }
            const during = await next;
            if (!current()) return;
            await startCue(during, "DURING", state.cueOffset)?.ended;
            if (!current()) return;
            storeState({ ...state, cueStage: "DONE", cueOffset: 0 });
            errorMessage = during.warning || warning || "";
        } catch {
            if (current()) {
                storeState({ ...state, cueStage: "DONE", cueOffset: 0 });
                errorMessage = "Could not play a countdown message.";
            }
        } finally {
            if (runningSequence === sequence) runningSequence = null;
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

        const run = { id: state.runId, abort: new AbortController() };
        pendingAlarm = run;
        audioFailed = false;
        render();
        try {
            const completion = await loadCue(state, "END", run.abort.signal);
            if (pendingAlarm !== run || state?.runId !== run.id) return;
            if (startCue(completion, "END")) return;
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
                void playRunning();
            }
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
                stopSequence();
                render();
                return;
            }
            storeState({ ...state, phase: "finished", remainingMs: 0, deadline: null });
            stopSequence();
            void alarm();
        } else if (state) {
            render();
        }
    }

    function toggle() {
        if (!state && currentEntry) {
            const durationMs = (currentEntry.countdownSeconds ?? defaultSeconds) * 1000;
            storeState({ ...currentEntry, runId: runId(), durationMs, remainingMs: durationMs,
                deadline: Date.now() + durationMs, phase: "running", cueStage: "START", cueOffset: 0 });
            void enableSound();
        } else if (state?.phase === "running") {
            const left = remaining(state);
            if (!left) {
                tick();
                return;
            }
            const cueOffset = stopSequence();
            storeState({ ...state, remainingMs: left, deadline: null, phase: "paused", cueOffset });
        } else if (state?.phase === "paused") {
            storeState({ ...state, deadline: Date.now() + state.remainingMs, phase: "running" });
            void enableSound();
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
                stopSequence();
                storeState({ ...state, phase: "stopped", remainingMs: remaining(state), deadline: null });
            }
        });
        root.querySelector("[data-countdown-reset]").addEventListener("click", () => storeState(null));
        root.querySelector("[data-countdown-save]").addEventListener("click", saveTime);
        root.querySelector("[data-countdown-sound]").addEventListener("click", () => void enableSound(true));
        root.querySelector("[data-countdown-silence]").addEventListener("click", () => {
            if (state?.phase === "running" || state?.phase === "paused") {
                storeState({ ...state, cueStage: "DONE", cueOffset: 0 });
            }
            silence();
        });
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
        if (state?.runId !== previousRun) {
            runningClips = null;
            silence();
        }
        else {
            if (state?.phase !== "running" || state.cueStage === "DONE") stopSequence();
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
