(() => {
    const controls = document.querySelector("#statusModal");
    if (!controls || !window.dttCountdown) return;
    const { entryId, topicId, localDate, title, countdownSeconds, alarmSound } = controls.dataset;
    window.dttCountdown.setEntry({
        id: Number(entryId), topicId: Number(topicId), localDate, title,
        countdownSeconds: Number(countdownSeconds), alarmSound
    });
})();

(() => {
    const form = document.getElementById("move-outcome");
    if (!form) return;
    const step = form.elements.nextStep;
    let submitting = false;
    form.addEventListener("submit", event => {
        if (event.submitter?.value === "DONE" && step.value.trim() && step.value !== step.defaultValue
            && !confirm("Done clears this step. Discard your edit and mark the topic done?")) {
            event.preventDefault();
            return;
        }
        submitting = true;
    });
    window.addEventListener("beforeunload", event => {
        if (!submitting && step.value !== step.defaultValue) {
            event.preventDefault();
            event.returnValue = "";
        }
    });
})();

(() => {
    const panel = document.getElementById("move-speech");
    if (!panel) return;
    const button = panel.querySelector("button");
    const auto = panel.querySelector("input");
    const status = panel.querySelector("[role=status]");
    const key = "dtt.move.read." + (document.getElementById("dtt-countdown")?.dataset.scope || location.pathname);
    const AudioEngine = window.AudioContext || window.webkitAudioContext;
    let audio, playing, pending;

    function stop() {
        pending?.abort();
        pending = null;
        if (playing) {
            playing.onended = null;
            playing.stop();
            playing = null;
        }
        button.textContent = "Read aloud";
        button.setAttribute("aria-pressed", "false");
        status.textContent = "";
    }

    async function read() {
        stop();
        if (!AudioEngine) { status.textContent = "Audio is unavailable in this browser."; return; }
        if (window.dttMusic?.active) { status.textContent = "Stop shuffle music before reading."; return; }
        if (window.dttCountdown?.hasAudio()) { status.textContent = "Pause timer sound before reading."; return; }
        const request = pending = new AbortController();
        button.textContent = "Stop reading";
        button.setAttribute("aria-pressed", "true");
        status.textContent = "Preparing local speech...";
        try {
            audio ??= new AudioEngine();
            if (audio.state !== "running") {
                await Promise.race([audio.resume(), new Promise(resolve => setTimeout(resolve, 500))]);
            }
            if (request !== pending) return;
            if (audio.state !== "running") {
                stop();
                status.textContent = "Select Read aloud to allow playback.";
                return;
            }
            const { topic, revision, small, active } = panel.dataset;
            const response = await window.dttSession.write(panel.dataset.url, {
                method: "POST", signal: request.signal, body: new URLSearchParams({ topicId: topic, revision, small, active })
            });
            if (!response.ok) throw new Error();
            const buffer = await audio.decodeAudioData(await response.arrayBuffer());
            if (request !== pending) return;
            if (window.dttCountdown?.hasAudio() || document.hidden) { stop(); return; }
            playing = audio.createBufferSource();
            playing.buffer = buffer;
            const gain = audio.createGain();
            gain.gain.value = Number(response.headers.get("X-Countdown-Volume") ?? 100) / 100;
            playing.connect(gain).connect(audio.destination);
            playing.onended = () => { playing = null; stop(); };
            playing.start();
            status.textContent = "";
        } catch (error) {
            if (request !== pending) return;
            stop();
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error);
            else status.textContent = "Could not read this move. Refresh or check Piper in Voice settings.";
        }
    }

    button.addEventListener("click", () => pending ? stop() : read());
    auto.addEventListener("change", () => {
        try { localStorage.setItem(key, auto.checked ? "1" : "0"); } catch { /* Session only. */ }
        if (auto.checked) read();
        else stop();
    });
    for (const name of ["dtt-watch-sound", "dtt-timer-changed", "dtt-music-changed"]) document.addEventListener(name, stop);
    document.addEventListener("click", e => {
        if (e.target.closest("[data-countdown-toggle], [data-dictation-target]")) stop();
    }, true);
    document.addEventListener("visibilitychange", () => { if (document.hidden) stop(); });
    window.addEventListener("pagehide", stop);
    try { auto.checked = localStorage.getItem(key) === "1"; } catch { /* Default off. */ }
    if (auto.checked && !document.hidden) read();
})();
