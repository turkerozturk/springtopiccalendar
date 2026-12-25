(() => {
    const panel = document.getElementById("dtt-idle");
    if (!panel || window.dttIdle) return;
    window.dttIdle = { capture, refresh, configure, saved };

    const output = panel.querySelector("[data-idle-time]");
    const add = panel.querySelector("[data-idle-add]");
    const reset = panel.querySelector("[data-idle-reset]");
    let resetting = false;
    const handoff = panel.querySelector("[data-idle-handoff]");
    const mute = panel.querySelector("[data-idle-mute]");
    const sound = panel.querySelector("[data-idle-sound]");
    const finder = document.getElementById("tracker-quick-add");
    const threshold = Number(panel.dataset.minutes) * 60;
    let urls = [];
    let levels;
    let feedbackTimer;
    let revision = 0;
    const scope = "dtt.idle." + panel.dataset.scope;
    const mutedKey = scope + ".muted";
    const AudioEngine = window.AudioContext ?? window.webkitAudioContext;
    let state;
    let refreshedAt;
    let refreshing = false;
    let available = false;
    let locallyMuted;
    let audio;
    let reminder;
    const buffers = new Map();

    function configure(data) {
        const next = [data.alarm && data.alarmVolume > 0 && panel.dataset.alarm,
            data.speech && data.speechAvailable && data.speechVolume > 0 && panel.dataset.speech].filter(Boolean);
        const volumes = { [panel.dataset.alarm]: data.alarmVolume, [panel.dataset.speech]: data.speechVolume };
        if (String(urls) !== String(next) || JSON.stringify(levels) !== JSON.stringify(volumes)) {
            reminder?.abort.abort();
            urls = next;
            levels = volumes;
            buffers.clear();
            update();
        }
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

    async function refresh() {
        if (refreshing) return;
        refreshing = true;
        const version = revision;
        try {
            const response = await fetch(panel.dataset.url, { cache: "no-store", redirect: "manual",
                signal: AbortSignal.timeout(4500) });
            if (!response.ok) return;
            const data = await response.json();
            if (version !== revision) return;
            state = data;
            refreshedAt = performance.now();
        } catch {
            // An unreachable timer service should never trigger a reminder.
        } finally {
            refreshing = false;
            update();
            if (version !== revision) void refresh();
        }
    }

    async function unlockSound() {
        if (!AudioEngine) return;
        try {
            audio ??= new AudioEngine();
            await audio.resume();
        } catch {
            // The sound button stays available when the browser requires another gesture.
        }
        update();
    }

    async function play(url, signal) {
        let clip = buffers.get(url);
        if (!clip) {
            const response = await fetch(url, { signal });
            if (!response.ok || response.status === 204) return;
            clip = {
                buffer: await audio.decodeAudioData(await response.arrayBuffer())
            };
            buffers.set(url, clip);
        }
        if (signal.aborted) return;
        const source = audio.createBufferSource();
        source.buffer = clip.buffer;
        const gain = audio.createGain();
        gain.gain.value = levels[url] / 100;
        source.connect(gain).connect(audio.destination);
        const stop = () => source.stop();
        await new Promise(resolve => {
            source.onended = resolve;
            signal.addEventListener("abort", stop, { once: true });
            source.start();
        });
        signal.removeEventListener("abort", stop);
        source.disconnect();
        gain.disconnect();
    }

    async function repeat(signal) {
        while (!signal.aborted) {
            for (const url of urls) {
                if (signal.aborted) break;
                try { await play(url, signal); } catch { /* A missing cue can be retried on the next cycle. */ }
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
        const due = overdue && urls.length > 0 && !isMuted() && !music;
        mute.hidden = !due;
        sound.hidden = !due || !AudioEngine || audio?.state === "running";
        const mayPlay = due && !window.dttCountdown?.hasAudio() && audio?.state === "running" && !finder?.open &&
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
    add.addEventListener("click", () => {
        const claim = capture();
        if (claim) window.dttTopicFinder?.open(claim);
        update();
    });
    mute.addEventListener("click", () => {
        locallyMuted = state.since;
        try { localStorage.setItem(mutedKey, String(locallyMuted)); } catch {}
        update();
    });
    sound.addEventListener("click", unlockSound);
    configure({ alarm: panel.dataset.alarmOn === "true", speech: panel.dataset.speechOn === "true",
        speechAvailable: true, alarmVolume: Number(panel.dataset.alarmVolume), speechVolume: Number(panel.dataset.speechVolume) });
    if (urls.length) document.addEventListener("pointerdown", unlockSound, { capture: true, once: true });
    panel.querySelector("[data-open-sounds]").addEventListener("click", unlockSound);
    document.addEventListener("dtt-music-changed", update);
    finder?.addEventListener("close", () => { void refresh(); });
    window.addEventListener("focus", refresh);
    window.addEventListener("blur", update);
    window.addEventListener("storage", event => {
        if (event.key === mutedKey) update();
    });
    window.addEventListener("pagehide", () => reminder?.abort.abort());
    window.addEventListener("pageshow", () => { void refresh(); });
    document.addEventListener("dtt-watch-sound", update);
    document.addEventListener("dtt-timer-changed", refresh);
    setInterval(refresh, 5000);
    setInterval(update, 500);
    void refresh();
})();
