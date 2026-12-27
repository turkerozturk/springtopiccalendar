(() => {
    const panel = document.getElementById("dtt-idle");
    if (!panel || window.dttIdle) return;
    window.dttIdle = { capture, refresh, configure, saved, preview, update };

    const output = panel.querySelector("[data-idle-time]");
    const add = panel.querySelector("[data-idle-add]");
    const reset = panel.querySelector("[data-idle-reset]");
    let resetting = false;
    const handoff = panel.querySelector("[data-idle-handoff]");
    const mute = panel.querySelector("[data-idle-mute]");
    const sound = panel.querySelector("[data-idle-sound]");
    const finder = document.getElementById("tracker-quick-add");
    let threshold = Number(panel.dataset.minutes) * 60;
    const problem = panel.querySelector("[data-idle-problem]");
    const messages = document.getElementById("idle-sounds")?.dataset;
    let phrase;
    let urls = [];
    let levels;
    let feedbackTimer, shiftUntil = 0;
    const shift = panel.querySelector("[data-idle-shift]");
    let revision = 0;
    const scope = "dtt.idle." + panel.dataset.scope;
    const mutedKey = scope + ".muted";
    const AudioEngine = window.AudioContext ?? window.webkitAudioContext;
    let state;
    let refreshedAt;
    let refreshing;
    let available = false;
    let locallyMuted;
    let audio;
    let reminder;
    const buffers = new Map();

    function configure(data) {
        if (data.minutes > 0) threshold = data.minutes * 60;
        const next = [data.alarm && data.alarmVolume > 0 && panel.dataset.alarm,
            data.speech && data.speechAvailable && data.speechVolume > 0 && panel.dataset.speech].filter(Boolean);
        const volumes = { [panel.dataset.alarm]: data.alarmVolume, [panel.dataset.speech]: data.speechVolume };
        if (phrase !== data.text || String(urls) !== String(next) || JSON.stringify(levels) !== JSON.stringify(volumes)) {
            reminder?.abort.abort();
            problem.hidden = true;
            phrase = data.text;
            urls = next;
            levels = volumes;
            buffers.clear();
        }
        update();
    }

    function saved(result) {
        const feedback = panel.querySelector("[data-idle-saved]");
        feedback.textContent = "✓ +" + window.dttDuration(result.creditedSeconds)
            + (result.credits.length > 1 ? " · " + result.credits.length + " entries" : "");
        feedback.hidden = false;
        clearTimeout(feedbackTimer);
        feedbackTimer = setTimeout(() => { feedback.hidden = true; update(); }, 6000);
        revision++;
        state = null;
        update();
        void refresh();
    }

    function isMuted() {
        if (locallyMuted === state?.since) return true;
        try { return localStorage.getItem(mutedKey) === String(state?.since); } catch { return false; }
    }

    function elapsed() {
        if (state?.since == null) return 0;
        return Math.max(0, Math.floor((state.serverNow - state.since + performance.now() - refreshedAt) / 1000));
    }

    function capture() {
        if (state?.since == null || performance.now() - refreshedAt >= 15_000) return null;
        const seconds = elapsed();
        const through = state.since + seconds * 1000;
        return seconds >= 1 ? { since: state.since, through, acrossDays: through > state.nextBoundary, lastTarget: state.lastTarget } : null;
    }

    function refresh() {
        return refreshing ??= readClock();
    }

    async function readClock() {
        const version = revision;
        try {
            const response = await fetch(panel.dataset.url, { cache: "no-store", redirect: "manual",
                signal: AbortSignal.timeout(4500) });
            if (!response.ok) return;
            const data = await response.json();
            if (version !== revision) return;
            if (state?.since != null && data.since != null && state.since !== data.since)
                shiftUntil = performance.now() + 5000;
            state = data;
            refreshedAt = performance.now();
            return true;
        } catch {
            // An unreachable timer service should never trigger a reminder.
        } finally {
            refreshing = null;
            update();
            if (version !== revision) void refresh();
        }
    }

    async function unlockSound() {
        if (!AudioEngine || audio?.state === "running") return;
        try {
            audio ??= new AudioEngine();
            await audio.resume();
        } catch {
            // The sound button stays available when the browser requires another gesture.
        }
        update();
    }

    async function play(url, signal, level, body) {
        const melody = url === panel.dataset.alarm;
        let clip = melody && buffers.get(url);
        if (!clip) {
            const response = body
                ? await window.dttSession.write(url, { method: "POST", signal, body })
                : await fetch(url, { signal, cache: "no-store", redirect: "error" });
            if (response.status === 204) throw new Error(response.headers.get("X-Idle-Voice") || "preparing");
            if (!response.ok) throw new Error(melody ? "alarmError" : "failed");
            clip = await audio.decodeAudioData(await response.arrayBuffer());
            // A new message or voice can have the same URL. Never reuse the previous speech buffer.
            if (melody && !signal.aborted) buffers.set(url, clip);
        }
        if (signal.aborted) return;
        const source = audio.createBufferSource();
        source.buffer = clip;
        const gain = audio.createGain();
        gain.gain.value = level / 100;
        source.connect(gain).connect(audio.destination);
        let stop;
        try {
            await new Promise(resolve => {
                stop = () => { source.stop(); resolve(); };
                source.onended = resolve;
                signal.addEventListener("abort", stop, { once: true });
                source.start();
            });
        } finally {
            signal.removeEventListener("abort", stop);
            source.onended = null;
            source.disconnect();
            gain.disconnect();
        }
    }

    async function preview(kind, level, text, signal) {
        // Some browsers leave resume() pending when autoplay is blocked.
        let timeout;
        try {
            await Promise.race([unlockSound(), new Promise(resolve => { timeout = setTimeout(resolve, 3000); })]);
        } finally { clearTimeout(timeout); }
        if (signal.aborted) return;
        if (audio?.state !== "running") throw new Error("playback");
        if (kind === "alarm") return play(panel.dataset.alarm, signal, level);
        const body = new URLSearchParams();
        if (text != null) body.set("text", text);
        return play(panel.dataset.preview, signal, level, body);
    }

    async function repeat(signal) {
        while (!signal.aborted) {
            // Check the server before repeating, even if another window cannot send storage events.
            if (await window.dttIdleSounds?.syncIfStale() === false) return;
            let error = "";
            for (const url of urls) {
                if (signal.aborted) break;
                try { await play(url, signal, levels[url]); }
                catch (failure) {
                    error = messages?.[failure.message] || (url === panel.dataset.alarm ? messages.alarmError : messages.playback);
                }
            }
            if (!signal.aborted) {
                problem.textContent = error;
                problem.hidden = !error;
            }
            if (signal.aborted) break;
            await new Promise(resolve => {
                const cancel = () => { clearTimeout(wait); resolve(); };
                const wait = setTimeout(() => {
                    signal.removeEventListener("abort", cancel);
                    resolve();
                }, 10_000);
                signal.addEventListener("abort", cancel, { once: true });
            });
        }
    }

    function update() {
        const fresh = state?.since != null && performance.now() - refreshedAt < 15_000;
        const seconds = elapsed();
        const music = window.dttMusic?.active;
        if (shift) shift.hidden = !fresh || performance.now() >= shiftUntil;
        panel.hidden = !fresh && !music && panel.querySelector("[data-idle-saved]").hidden &&
            panel.querySelector("[data-music-error]").hidden;
        panel.querySelector("[data-idle-label]").hidden = add.hidden = !fresh;
        if (fresh) output.textContent = window.dttDuration(seconds);
        add.disabled = !fresh || seconds < 1;
        if (handoff) handoff.hidden = !fresh;
        if (reset) reset.disabled = add.disabled || resetting;
        if (available !== !add.disabled) {
            available = !add.disabled;
            document.dispatchEvent(new Event("dtt-idle-availability"));
        }
        const overdue = fresh && seconds >= threshold;
        panel.toggleAttribute("data-overdue", overdue);
        const muted = overdue && isMuted();
        const due = overdue && urls.length > 0 && !muted && !music;
        mute.hidden = !overdue || (!urls.length && !muted);
        const label = muted ? mute.dataset.unmute : mute.dataset.mute;
        if (label && mute.textContent !== label) mute.textContent = label;
        if (!due) problem.hidden = true;
        window.dttIdleSounds?.status(muted, Boolean(music || window.dttCountdown?.hasAudio()));
        sound.hidden = !due || !AudioEngine || audio?.state === "running";
        const mayPlay = due && !window.dttIdleSounds?.testing && !window.dttCountdown?.hasAudio() && audio?.state === "running" && !finder?.open &&
            !document.getElementById("idle-sounds")?.open && !document.getElementById("idle-handoff")?.open &&
            (!navigator.locks ? document.hasFocus() : true);
        if (!mayPlay || (reminder && reminder.since !== state.since)) reminder?.abort.abort();
        if (!mayPlay || reminder) return;

        const run = { since: state.since, abort: new AbortController() };
        reminder = run;
        const playWhileIdle = () => repeat(run.abort.signal);
        const task = navigator.locks
            ? navigator.locks.request(scope, { ifAvailable: true }, lock => lock ? playWhileIdle() : undefined)
            : playWhileIdle();
        void task.catch(() => {}).finally(() => { if (reminder === run) reminder = null; });
    }

    reset?.addEventListener("click", async () => {
        const claim = capture();
        if (resetting || !claim || !window.confirm(reset.dataset.confirm.replace("{time}", output.textContent))) return;
        resetting = true;
        update();
        try {
            const result = await window.dttSession.write(panel.dataset.url + "/reset", {
                method: "POST", body: new URLSearchParams({ since: String(claim.since) })
            });
            if (!result.ok) throw new Error();
            const next = await result.json();
            revision++;
            state = next;
            refreshedAt = performance.now();
        } catch {
            window.alert(reset.dataset.failure);
        } finally {
            resetting = false;
            update();
            void refresh();
        }
    });
    let opening = false;
    add.addEventListener("click", async () => {
        if (opening) return;
        opening = true;
        try {
            if (!await refresh()) { window.alert(panel.dataset.unreachable); return; }
        } finally { opening = false; }
        const claim = capture();
        if (claim) window.dttTopicFinder?.open(claim);
        update();
    });
    mute.addEventListener("click", () => {
        if (state?.since == null) return;
        const resume = isMuted();
        locallyMuted = resume ? null : state.since;
        try {
            if (resume) localStorage.removeItem(mutedKey);
            else localStorage.setItem(mutedKey, String(locallyMuted));
        } catch {}
        if (resume) void unlockSound();
        update();
    });
    sound.addEventListener("click", unlockSound);
    configure({ alarm: panel.dataset.alarmOn === "true", speech: panel.dataset.speechOn === "true",
        speechAvailable: true, alarmVolume: Number(panel.dataset.alarmVolume), speechVolume: Number(panel.dataset.speechVolume) });
    function gesture() {
        if (!urls.length || audio?.state === "running") return;
        void unlockSound();
    }
    document.addEventListener("pointerdown", gesture, true);
    document.addEventListener("keydown", gesture, true);
    panel.querySelector("[data-open-sounds]").addEventListener("click", unlockSound);
    document.addEventListener("dtt-music-changed", update);
    finder?.addEventListener("close", () => { void refresh(); });
    window.addEventListener("focus", refresh);
    window.addEventListener("blur", update);
    window.addEventListener("storage", event => {
        if (event.key === mutedKey) {
            locallyMuted = null;
            update();
        }
    });
    window.addEventListener("pagehide", () => reminder?.abort.abort());
    window.addEventListener("pageshow", () => { void refresh(); });
    document.addEventListener("dtt-watch-sound", update);
    document.addEventListener("dtt-timer-changed", refresh);
    setInterval(refresh, 5000);
    setInterval(update, 500);
    void refresh();
})();
