(() => {
    const panel = document.getElementById("dtt-idle");
    if (!panel || window.dttIdle) return;
    window.dttIdle = { capture, refresh };

    const output = panel.querySelector("[data-idle-time]");
    const add = panel.querySelector("[data-idle-add]");
    const mute = panel.querySelector("[data-idle-mute]");
    const sound = panel.querySelector("[data-idle-sound]");
    const finder = document.getElementById("tracker-quick-add");
    const threshold = Number(panel.dataset.minutes) * 60;
    const urls = [panel.dataset.alarm, panel.dataset.speech].filter(Boolean);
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
        try {
            const response = await fetch(panel.dataset.url, { cache: "no-store", redirect: "manual",
                signal: AbortSignal.timeout(4500) });
            if (!response.ok) return;
            state = await response.json();
            refreshedAt = performance.now();
        } catch {
            // An unreachable timer service should never trigger a reminder.
        } finally {
            refreshing = false;
            update();
        }
    }

    async function unlockSound() {
        if (!AudioEngine || !urls.length) return;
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
                volume: Math.max(0, Math.min(100, Number(response.headers.get("X-Countdown-Volume") ?? 100))) / 100,
                buffer: await audio.decodeAudioData(await response.arrayBuffer())
            };
            buffers.set(url, clip);
        }
        if (signal.aborted) return;
        const source = audio.createBufferSource();
        source.buffer = clip.buffer;
        const gain = audio.createGain();
        gain.gain.value = clip.volume;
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
        panel.hidden = !fresh;
        if (fresh) output.textContent = window.dttDuration(seconds);
        add.disabled = !fresh || seconds < 1;
        if (available !== !add.disabled) {
            available = !add.disabled;
            document.dispatchEvent(new Event("dtt-idle-availability"));
        }
        const overdue = fresh && seconds >= threshold;
        panel.toggleAttribute("data-overdue", overdue);
        const due = overdue && urls.length > 0 && !isMuted();
        mute.hidden = !due;
        sound.hidden = !due || !AudioEngine || audio?.state === "running";
        const mayPlay = due && !window.dttCountdown?.hasAudio() && audio?.state === "running" && !finder?.open &&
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
    if (urls.length) document.addEventListener("pointerdown", unlockSound, { capture: true, once: true });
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
