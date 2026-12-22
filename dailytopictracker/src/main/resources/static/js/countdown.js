(() => {
    const widget = document.getElementById("dtt-countdown");
    if (!widget || window.dttCountdown) return;

    const modal = document.getElementById("statusModal");
    const key = "dtt.countdown." + widget.dataset.scope;
    const tabId = runId();
    const watchKey = key + ".watch-audio";
    let watch;
    const defaultSeconds = Number(widget.dataset.defaultSeconds);
    let storageAvailable = true;
    let state = readState();
    let currentEntry;
    let audio;
    let output;
    function mixer() {
        if (!output) {
            output = audio.createGain();
            output.connect(audio.destination);
        }
        output.gain.value = window.dttMusic?.active ? 0 : 1;
        return output;
    }
    document.addEventListener("dtt-music-changed", () => { if (output) mixer(); });
    let audioLease;
    let ringing;
    let pendingAlarm;
    let completedAudioRun;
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
    let reserving = false;
    let releasePending;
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
        toggle.disabled = otherEntry || Boolean(result) || saving || reserving;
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
        save.hidden = !result || timer.keepIdle || elapsed(timer) < 1;
        const soundActive = timer?.audioOwner === tabId && !audioFailed && audio?.state === "running";
        sound.hidden = !alarmEnabled || !timer || timer.phase === "stopped" || soundActive;
        setText(sound, timer?.phase === "finished" ? "Play completion audio" : "Enable sound");
        actions.querySelector("[data-countdown-silence]").hidden = !(ringing || pendingAlarm || cue || runningSequence) || !timer;
        stop.disabled = reset.disabled = save.disabled = saving || reserving;
        setText(reset, result ? (timer.keepIdle ? "Close" : "Discard") : "Reset");
    }

    function render() {
        window.dttStopwatches?.setCountdown(state);
        widget.hidden = !state;
        if (state) {
            setText(widget.querySelector("[data-countdown-topic]"), state.title);
            const date = widget.querySelector("[data-countdown-date]");
            date.dateTime = state.localDate;
            setText(date, state.localDate + (state.keepIdle ? " · " + widget.dataset.passive : ""));
            renderControls(widget, state);
        }
        const matched = state && currentEntry && String(currentEntry.id) === String(state.id) ? state : null;
        renderControls(modal, matched, currentEntry);
    }

    function ownsAudio(timer) {
        if (!timer || timer.audioOwner !== tabId) return false;
        const stored = storageAvailable ? readState() : state;
        return !storageAvailable || (stored?.runId === timer.runId &&
            stored.audioOwner === tabId && stored.phase === timer.phase);
    }

    function cueOffset(timer) {
        const offset = timer?.cueOffset ?? 0;
        if (cue && cue.phase !== "END") {
            return cue.offset + Math.max(0, audio.currentTime - cue.startedAt);
        }
        return timer?.cueStartedAt ? offset + Math.max(0, Date.now() - timer.cueStartedAt) / 1000 : offset;
    }

    function silence() {
        pendingAlarm?.abort.abort();
        pendingAlarm = null;
        stopSequence();
        stopCue();
        audioFailed = false;
        if (ringing) {
            ringing.disconnect();
            ringing.stop();
            ringing = null;
        }
        const lease = audioLease;
        audioLease = null;
        lease?.abort.abort();
        lease?.release?.();
        render();
    }

    function stopSequence() {
        runningSequence?.abort.abort();
        runningSequence = null;
        if (cue && cue.phase !== "END") stopCue();
    }

    function stopCue() {
        if (!cue) return;
        const stopped = cue;
        cue = null;
        stopped.source.disconnect();
        stopped.source.stop();
    }

    async function loadCue(timer, phase, signal) {
        const url = new URL(widget.dataset.timerMessageUrl + encodeURIComponent(timer.topicId) + "/" + phase, location.href);
        if (phase === "DURING") {
            if (timer.cueTrack) url.searchParams.set("track", timer.cueTrack);
            if (timer.cuePreviousTrack) url.searchParams.set("previousTrack", timer.cuePreviousTrack);
        }
        try {
            const response = await fetch(url, { signal });
            if (response.status === 204) return {};
            if (response.status === 202) return { warning: "A spoken countdown message is still being prepared." };
            if (!response.ok || !response.headers.get("Content-Type")?.startsWith("audio/")) {
                throw new Error("Countdown message audio unavailable");
            }
            const buffer = await audio.decodeAudioData(await response.arrayBuffer());
            const volume = Number(response.headers.get("X-Countdown-Volume") ?? 100);
            return {
                buffer,
                volume: Number.isFinite(volume) ? Math.min(100, Math.max(0, volume)) / 100 : 1,
                loop: response.headers.get("X-Countdown-Loop") === "true",
                shuffle: response.headers.get("X-Countdown-Shuffle") === "true",
                track: response.headers.get("X-Countdown-Track")
            };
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

    function startCue(clip, phase, offset = 0, owner = null) {
        if (!clip.buffer || clip.buffer.duration <= 0 || (!clip.loop && offset >= clip.buffer.duration)) return null;
        const source = audio.createBufferSource();
        source.buffer = clip.buffer;
        source.loop = phase === "DURING" && clip.loop;
        const gain = audio.createGain();
        gain.gain.value = clip.volume;
        source.connect(gain).connect(mixer());
        const playing = { source, phase, offset, startedAt: audio.currentTime };
        playing.ended = new Promise(resolve => {
            source.onended = () => {
                source.disconnect();
                gain.disconnect();
                if (cue === playing) cue = null;
                resolve();
                render();
            };
        });
        source.start(0, source.loop ? offset % clip.buffer.duration : offset);
        if (owner) owner.source = source;
        else cue = playing;
        render();
        return playing;
    }

    // A playback request belongs to this tab. A polling response must never start audio.
    function ownerToken() {
        try { return localStorage.getItem(watchKey); }
        catch { return watch?.token; }
    }

    function muteWatch() {
        const old = watch;
        if (!old) return;
        watch = null;
        old.abort.abort();
        old.source?.disconnect();
        old.source?.stop();
        if (ownerToken() === old.token) {
            try { localStorage.removeItem(watchKey); } catch { /* local playback only */ }
        }
        document.dispatchEvent(new Event("dtt-watch-sound"));
    }

    async function playWatch(timer) {
        const Audio = window.AudioContext || window.webkitAudioContext;
        if (!Audio || !alarmEnabled || state?.phase === "running") return false;
        muteWatch();
        silence();
        const token = timer.runId + ":" + tabId;
        const owner = { token, runId: timer.runId, abort: new AbortController() };
        watch = owner;
        const signal = owner.abort.signal;
        let shared = false;
        try {
            localStorage.setItem(watchKey, token);
            shared = true;
        } catch { /* Web Locks can still prevent overlapping audio. */ }
        document.dispatchEvent(new Event("dtt-watch-sound"));
        const current = () => watch === owner && (!shared || ownerToken() === token);
        async function play() {
            if (!current()) return true;
            const music = loadCue(timer, "DURING", signal);
            const start = await loadCue(timer, "START", signal);
            if (!current()) return true;
            await startCue(start, "START", 0, owner)?.ended;
            let clip = await music;
            while (current() && clip.buffer) {
                const playing = startCue(clip, "DURING", 0, owner);
                if (!playing) break;
                await playing.ended;
                if (!current() || !clip.shuffle) break;
                clip = await loadCue({ ...timer, cuePreviousTrack: clip.track }, "DURING", signal);
            }
            return Boolean(start.buffer || clip.buffer);
        }
        try {
            audio ??= new Audio();
            await audio.resume();
            if (audio.state !== "running") return false;
            // Use the countdown audio lock too. The previous owner disconnects before we start.
            return navigator.locks ? await navigator.locks.request(key + ".audio",
                shared ? { signal } : { ifAvailable: true }, lock => lock ? play() : false) : await play();
        } catch {
            return signal.aborted;
        } finally {
            if (watch === owner) muteWatch();
        }
    }

    async function playRunning() {
        const timer = state;
        if (timer?.phase !== "running" || !ownsAudio(timer) || remaining(timer) === 0 ||
            audio?.state !== "running" || runningSequence) return;
        const stage = timer.cueStage ?? (timer.midpointPlayed ? "DONE" : "START");
        if (stage === "DONE") return;
        const sequence = { abort: new AbortController() };
        runningSequence = sequence;
        const signal = sequence.abort.signal;
        const current = () => runningSequence === sequence && state?.runId === timer.runId &&
            state.phase === "running" && remaining(state) > 0 && ownsAudio(state);
        async function playStage(clip, phase) {
            const playing = startCue(clip, phase, state.cueOffset);
            if (!playing) return;
            storeState({ ...state, cueStartedAt: Date.now(),
                ...(phase === "DURING" ? { cueTrack: clip.track, cuePreviousTrack: null } : {}) });
            await playing.ended;
        }

        let warning;
        try {
            // Decode the next sound while the opening sound plays, so there is no gap for a ready clip.
            const next = loadRunningCue(timer, "DURING", signal);
            if (stage === "START") {
                const opening = await loadRunningCue(timer, "START", signal);
                if (!current()) return;
                warning = opening.warning;
                await playStage(opening, "START");
                if (!current()) return;
                if (runningClips?.runId === timer.runId) delete runningClips.START;
                storeState({ ...state, cueStage: "DURING", cueOffset: 0, cueStartedAt: null });
                if (warning) {
                    errorMessage = warning;
                    render();
                }
            }
            let during = await next;
            while (current()) {
                if (state.cueTrack && state.cueTrack !== during.track) {
                    // The saved file may have been removed while playback was paused.
                    storeState({ ...state, cueOffset: 0, cueStartedAt: null });
                }
                await playStage(during, "DURING");
                if (!current()) return;
                if (!during.shuffle || !during.buffer) break;

                if (runningClips?.runId === timer.runId) delete runningClips.DURING;
                storeState({ ...state, cueTrack: null, cuePreviousTrack: during.track, cueOffset: 0, cueStartedAt: null });
                during = await loadRunningCue(state, "DURING", signal);
            }
            if (!current()) return;
            storeState({ ...state, cueStage: "DONE", cueOffset: 0, cueStartedAt: null, cueTrack: null, cuePreviousTrack: null });
            errorMessage = during.warning || warning || "";
        } catch {
            if (current()) {
                storeState({ ...state, cueStage: "DONE", cueOffset: 0, cueStartedAt: null });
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

    async function alarm(replay = false) {
        if (!alarmEnabled || !ownsAudio(state) || state.phase !== "finished" ||
            audio?.state !== "running" || ringing || pendingAlarm) return;
        if (!replay && completedAudioRun === state.runId) return;
        completedAudioRun = state.runId;

        const run = { id: state.runId, abort: new AbortController() };
        pendingAlarm = run;
        audioFailed = false;
        render();
        const current = () => pendingAlarm === run && state?.runId === run.id && ownsAudio(state);
        try {
            const completion = await loadCue(state, "END", run.abort.signal);
            if (!current()) return;
            try {
                await startCue(completion, "END")?.ended;
            } catch {
                // An unavailable completion clip still leaves the configured alarm.
            }
            if (!current()) return;
            const clip = await loadClip(state.alarmSound);
            if (!current()) return;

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
            source.connect(mixer());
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

    function playWithLease(replay = false) {
        if (!alarmEnabled || !ownsAudio(state) || audio?.state !== "running") return;
        const play = () => {
            if (state.phase === "finished") void alarm(replay);
            else void playRunning();
        };
        if (!navigator.locks || audioLease?.release) {
            play();
            return;
        }
        if (audioLease) return;

        // An explicit handoff waits for the previous tab to stop its sources.
        const lease = { abort: new AbortController(), runId: state.runId };
        audioLease = lease;
        void navigator.locks.request(key + ".audio", { signal: lease.abort.signal }, async () => {
            if (audioLease !== lease || state?.runId !== lease.runId || !ownsAudio(state)) return;
            const released = new Promise(resolve => { lease.release = resolve; });
            play();
            await released;
        }).catch(() => {
            if (!lease.abort.signal.aborted) audioFailed = true;
        }).finally(() => {
            if (audioLease === lease) audioLease = null;
            render();
        });
    }

    async function enableSound(replay = false) {
        const Audio = window.AudioContext || window.webkitAudioContext;
        const timer = state;
        if (!alarmEnabled || !Audio || !timer) return;
        if (timer.phase === "paused" && ownerToken()) return;
        muteWatch();
        try { localStorage.removeItem(watchKey); } catch { /* no shared state */ }
        try {
            audio ??= new Audio();
            await audio.resume();
            if (storageAvailable) state = readState();
            if (state?.runId !== timer.runId || state.phase === "stopped" || audio.state !== "running") return;
            if (state.audioOwner !== tabId) {
                const offset = cueOffset(state);
                storeState({ ...state, audioOwner: tabId, cueOffset: offset, cueStartedAt: null });
            }
            if (state.phase !== "finished") void loadClip(state.alarmSound).catch(() => {});
            playWithLease(replay);
        } catch {
            audioFailed = true;
        } finally {
            render();
        }
    }

    function syncAudio(previousRun) {
        if (state?.runId !== previousRun || state?.audioOwner !== tabId) runningClips = null;
        if (!state || state.runId !== previousRun || state.audioOwner !== tabId) {
            if (audioLease || runningSequence || cue || ringing || pendingAlarm) silence();
        } else if (state.phase === "finished") {
            stopSequence();
            playWithLease();
        } else if (state.phase !== "running" || state.cueStage === "DONE") {
            stopSequence();
        }
        render();
    }

    function finishSegment(timer, left) {
        if (!timer.intervals || timer.phase !== "running") return timer.intervals;
        const start = timer.deadline - timer.remainingMs;
        const end = timer.deadline - left;
        return end > start ? [...timer.intervals, { start, end }] : timer.intervals;
    }

    function tick() {
        if (state?.phase !== "running" || remaining(state) > 0) {
            if (state) render();
            return;
        }
        const previousRun = state.runId;
        const stored = storageAvailable ? readState() : state;
        if (storageAvailable) state = stored;
        if (state?.runId === previousRun && state.phase === "running" && remaining(state) === 0) {
            storeState({ ...state, phase: "finished", remainingMs: 0, intervals: finishSegment(state, 0), deadline: null, cueStartedAt: null });
        }
        // A passive tab can mark the timer finished. Playback remains with the sound owner.
        syncAudio(previousRun);
    }

    async function release(timer) {
        if (!timer?.runId) return true;
        if (releasePending) return releasePending;
        releasePending = (async () => {
            try {
                const response = await window.dttSession.write(widget.dataset.timersUrl + "/countdown/" + (timer.reservationId ?? timer.runId), {
                    method: "DELETE"
                });
                if (response.ok) document.dispatchEvent(new Event("dtt-timer-changed"));
                return response.ok;
            } catch (error) {
                if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error);
                return false;
            }
        })();
        try { return await releasePending; } finally { releasePending = null; }
    }

    async function toggle() {
        if (reserving) return;
        if (state?.phase === "running") {
            const left = remaining(state);
            if (!left) {
                tick();
                return;
            }
            const offset = cueOffset(state);
            stopSequence();
            storeState({ ...state, remainingMs: left, intervals: finishSegment(state, left), deadline: null, phase: "paused", cueOffset: offset, cueStartedAt: null });
            void release(state);
            return;
        }
        const previous = state;
        const entry = currentEntry;
        if (previous ? previous.phase !== "paused" : !entry) return;
        const durationMs = previous?.remainingMs ?? (entry.countdownSeconds ?? defaultSeconds) * 1000;
        const id = previous?.runId ?? runId();
        const reservationId = runId();
        const keepIdle = previous ? Boolean(previous.keepIdle) : Boolean(window.dttStopwatches?.keepIdle(entry.topicId));
        reserving = true;
        render();
        try {
            if (previous && !await release(previous)) {
                errorMessage = "Could not release the paused countdown. Try again.";
                return;
            }
            const response = await window.dttSession.write(widget.dataset.timersUrl + "/countdown", {
                method: "POST", headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ runId: reservationId, keepIdle, entryId: Number(previous?.id ?? entry.id), seconds: Math.ceil(durationMs / 1000) })
            });
            if (response.status === 409) {
                errorMessage = "Stop all active stopwatches or the other countdown first.";
                document.querySelector("#tracker-cell-message")?.dispatchEvent(new CustomEvent("timer-conflict",
                    { detail: errorMessage }));
                return;
            }
            if (!response.ok) throw new Error();
            const { deadline } = await response.json();
            document.dispatchEvent(new Event("dtt-timer-changed"));
            storeState({ ...(previous ?? { ...entry, keepIdle, runId: id, durationMs, remainingMs: durationMs, intervals: [],
                cueStage: "START", cueOffset: 0 }), reservationId, phase: "running", deadline: deadline - (Math.ceil(durationMs / 1000) * 1000 - durationMs) });
            void enableSound();
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error);
            errorMessage = "Could not start the countdown. Try again.";
        } finally {
            reserving = false;
            render();
        }
    }

    async function saveTime() {
        const timer = state;
        const seconds = timer ? elapsed(timer) : 0;
        if (saving || timer?.keepIdle || seconds < 1 || !["stopped", "finished"].includes(timer.phase)) return;
        const check = new CustomEvent("countdown-before-save", { cancelable: true, detail: { id: timer.id } });
        if (!document.dispatchEvent(check)) return;

        saving = true;
        errorMessage = "";
        render();
        try {
            const response = await window.dttSession.write(widget.dataset.cellUrl + "/" + timer.id + "/countdown", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ runId: timer.runId, topicId: timer.topicId, localDate: timer.localDate, seconds, intervals: timer.intervals })
            });
            if (!response.ok) {
                errorMessage = response.status === 404 || response.status === 409
                    ? "Could not add time. The entry may have moved or been removed." : "Could not save the time. Try again.";
                return;
            }

            const result = await response.json();
            document.dispatchEvent(new CustomEvent("countdown-saved", { detail: result }));
            if (state?.runId === timer.runId) storeState(null);
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error);
            errorMessage = "Time is still available. Try saving it again.";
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
                const left = remaining(state);
                storeState({ ...state, phase: "stopped", remainingMs: left, intervals: finishSegment(state, left), deadline: null });
                void release(state);
            }
        });
        root.querySelector("[data-countdown-reset]").addEventListener("click", async () => {
            const timer = state;
            if (timer?.phase === "running" && !await release(timer)) return;
            if (state?.runId === timer?.runId) storeState(null);
        });
        root.querySelector("[data-countdown-save]").addEventListener("click", saveTime);
        root.querySelector("[data-countdown-sound]").addEventListener("click", () => void enableSound(true));
        root.querySelector("[data-countdown-silence]").addEventListener("click", () => {
            if (state?.phase === "running" || state?.phase === "paused") {
                storeState({ ...state, cueStage: "DONE", cueOffset: 0, cueStartedAt: null });
            }
            silence();
        });
    }

    window.dttCountdown = {
        soundEnabled: alarmEnabled,
        playWatch,
        muteWatch,
        get audibleWatch() { return watch?.runId; },
        hasAudio() {
            return Boolean(watch || ringing || pendingAlarm || (state?.phase === "running" && state.audioOwner)
                || window.dttStopwatches?.hasRun(ownerToken()?.split(":")[0]));
        },
        overlaps(start, end) {
            if (!state || state.keepIdle) return false;
            const segments = finishSegment(state, remaining(state));
            return segments?.some(part => part.start < end && part.end > start) ?? false;
        },
        async beforeStopwatch() {
            tick();
            if (reserving || state?.phase === "running") return false;
            if (state?.phase === "paused" || state?.phase === "stopped") return release(state);
            return true;
        },
        setEntry(entry) {
            currentEntry = entry;
            render();
        }
    };

    window.addEventListener("storage", event => {
        if (event.key === watchKey) {
            const token = ownerToken();
            if (watch && token !== watch.token) muteWatch();
            if (token && !watch && (audioLease || ringing || pendingAlarm)) silence();
            return;
        }
        if (event.key !== key) return;
        const previousRun = state?.runId;
        state = readState();
        errorMessage = "";
        syncAudio(previousRun);
    });
    window.addEventListener("pagehide", () => {
        muteWatch();
        if (!ownsAudio(state)) return;
        const offset = cueOffset(state);
        silence();
        storeState({ ...state, audioOwner: null, cueOffset: offset, cueStartedAt: null });
    });
    window.addEventListener("pageshow", event => {
        if (event.persisted && storageAvailable) {
            const previousRun = state?.runId;
            state = readState();
            syncAudio(previousRun);
        }
        tick();
    });
    document.addEventListener("visibilitychange", tick);
    setInterval(tick, 250);
    render();
})();
