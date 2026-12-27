(() => {
    const panel = document.getElementById("dtt-idle");
    const dialog = document.getElementById("idle-sounds");
    if (!panel || !dialog || window.dttMusic) return;
    const form = dialog.querySelector("form");
    const fields = form.elements;
    const group = form.querySelector("fieldset");
    const message = form.querySelector("[data-message]");
    const player = new Audio();
    const track = dialog.querySelector("[data-track]");
    const musicError = panel.querySelector("[data-music-error]");
    const play = dialog.querySelector("[data-play]");
    const next = dialog.querySelector("[data-next]");
    const scope = "dtt.idle." + panel.dataset.scope;
    const key = scope + ".music";
    const tab = crypto.getRandomValues(new Uint32Array(4)).join("-");
    const remote = scope + ".preferences";
    let settings, pending, previous, owner, saving = false, reading, errorTimeout;
    const sliders = [...form.querySelectorAll("[type=range]")];
    const stops = [panel, dialog].map(root => root.querySelector("[data-music-stop]"));

    function volume() {
        for (const slider of sliders) slider.labels[0].querySelector("output").value = slider.value + "%";
        player.volume = fields.musicVolume.valueAsNumber / 100;
    }

    const main = document.getElementById("idle-reminder");
    const forms = [form, main].filter(Boolean);
    const captions = dialog.dataset;
    const previewKey = scope + ".testing";
    let lastSync = 0, retryAfter = 0, test, remoteTestUntil = remoteTest();
    let popupDirty = false;

    function remoteTest() {
        try { return Number(localStorage.getItem(previewKey)) || 0; } catch { return 0; }
    }

    function status(muted, busy) {
        for (const root of forms) {
            if (root === form && !dialog.open) continue;
            const f = root.elements;
            const zero = (f.alarm.checked && Number(f.alarmVolume.value) === 0) ||
                (f.speech.checked && Number(f.speechVolume?.value ?? settings?.speechVolume) === 0);
            const output = root.querySelector("[data-idle-status]");
            const label = muted ? captions.muted : busy ? captions.busy : zero ? captions.zero : "";
            if (output.textContent !== label) output.textContent = label;
        }
    }

    function render(data, force = false) {
        const before = settings;
        settings = data;
        lastSync = Date.now();
        retryAfter = 0;
        // Merge changes field by field. Moving the music slider must not re-enable an alarm
        // another tab has just disabled, even if the popup is still open.
        const unchanged = (field, prop) => !before || String(field[prop]) === String(before[field.name]);
        for (const field of [fields.alarm, fields.speech, ...sliders]) {
            const prop = field.type === "checkbox" ? "checked" : "value";
            if (force || !popupDirty || unchanged(field, prop)) field[prop] = data[field.name];
        }
        if (force || !popupDirty) {
            popupDirty = false;
            form.querySelector("[data-unsaved]").textContent = "";
        }
        volume();
        for (const root of forms) {
            const speechLevel = root === main ? " · " + captions.speechVolume + " " + data.speechVolume + "%" : "";
            root.querySelector("[data-piper-state]").textContent = (captions[data.speechState] || "") + speechLevel;
            root.querySelector("[data-piper]").hidden = !["off", "missing", "failed"].includes(data.speechState);
        }
        if (main) {
            // A user may be typing a phrase while a different tab saves the music volume.
            for (const name of ["alarm", "speech", "alarmVolume", "minutes", "text"]) {
                const field = main.elements.namedItem(name);
                const prop = field.type === "checkbox" ? "checked" : "value";
                if (!before ? field.dataset.touched !== "true" : String(field[prop]) === String(before[name]))
                    field[prop] = data[name];
            }
            main.elements.text.required = main.elements.speech.checked;
            for (const name of ["speechVolume", "musicVolume"]) {
                const field = document.getElementById("playback-volume").elements.namedItem(name);
                if (before && field.value === String(before[name])) field.value = data[name];
            }
        }
        window.dttIdle?.configure(data);
    }

    // Do not persist the spoken text or the model path. Re-read the authoritative values on notification.
    function publishSettings(data) {
        const { alarm, speech, speechAvailable, alarmVolume, speechVolume, musicVolume } = data;
        try { localStorage.setItem(remote, JSON.stringify({
            data: { alarm, speech, speechAvailable, alarmVolume, speechVolume, musicVolume }, at: Date.now()
        })); } catch {}
    }

    async function sync(force = false) {
        if (saving) return false;
        if (reading && !force) return reading.promise;
        reading?.abort();
        const request = reading = new AbortController();
        const timeout = setTimeout(() => request.abort(), 6000);
        request.promise = (async () => {
            try {
                const response = await fetch(dialog.dataset.url, { cache: "no-store", redirect: "error", signal: request.signal });
                if (!response.ok) throw new Error();
                const data = await response.json();
                if (request !== reading) return false;
                render(data);
                return true;
            } catch {
                if (request === reading) {
                    retryAfter = Date.now() + 5000;
                    if (dialog.open) message.textContent = captions.error;
                }
                return false;
            } finally {
                clearTimeout(timeout);
                if (request === reading) reading = null;
            }
        })();
        return request.promise;
    }

    window.dttIdleSounds = {
        get testing() { return Boolean(test) || remoteTestUntil > Date.now(); },
        status,
        syncIfStale: () => Date.now() - lastSync < 9000 || (Date.now() >= retryAfter && sync())
    };
    window.addEventListener("pageshow", async event => {
        if (main || event.persisted) {
            if (await sync(true) && main?.dataset.publish === "true") {
                main.dataset.publish = "false";
                publishSettings(settings);
            }
        } else lastSync = Date.now(); // Initial HTML already contains the saved settings.
    });
    window.addEventListener("focus", () => { if (!dialog.open) void sync(); });
    setInterval(() => {
        if ((dialog.open || main) && settings?.speechState === "preparing") void sync();
    }, 4000);

    function stopTest() {
        if (test) test.abort();
    }

    async function trySound(root, kind) {
        if (test) return;
        const result = root.querySelector("[data-test-result]");
        const stop = root.querySelector("[data-test-stop]");
        const field = root.elements.namedItem(kind + "Volume");
        const level = field ? field.valueAsNumber : (settings?.speechVolume ?? Number(panel.dataset.speechVolume));
        if (!level || level < 0 || level > 100) { result.textContent = captions.zero; return; }
        if (window.dttMusic.active || window.dttCountdown?.hasAudio()) { result.textContent = captions.busy; return; }
        const phrase = root.elements.namedItem("text");
        if (kind === "speech" && phrase && !phrase.value.trim()) { phrase.focus(); return; }
        const request = test = new AbortController();
        const until = Date.now() + 90000;
        try { localStorage.setItem(previewKey, String(until)); } catch {}
        stop.hidden = false;
        result.textContent = captions.testing;
        window.dttIdle.update();
        try {
            await window.dttIdle.preview(kind, level, phrase?.value, request.signal);
            result.textContent = request.signal.aborted ? captions.stopped : captions.finished;
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error, root);
            result.textContent = request.signal.aborted ? captions.stopped :
                captions[error.message] || (kind === "alarm" ? captions.alarmError : captions.playback);
        } finally {
            test = null;
            stop.hidden = true;
            try { if (remoteTest() === until) localStorage.removeItem(previewKey); } catch {}
            window.dttIdle.update();
        }
    }
    for (const root of forms) {
        for (const button of root.querySelectorAll("[data-test-sound]")) {
            button.addEventListener("click", () => trySound(root, button.dataset.testSound));
        }
        root.querySelector("[data-test-stop]").addEventListener("click", stopTest);
        root.addEventListener("input", event => {
            event.target.dataset.touched = "true";
            root.querySelector("[data-unsaved]").textContent = captions.dirty;
            if (root === main) main.elements.text.required = main.elements.speech.checked;
            else { popupDirty = true; volume(); message.textContent = ""; }
            window.dttIdle.update();
        });
    }
    async function open() {
        if (dialog.open) return;
        dialog.showModal();
        window.dttIdle.update();
        group.disabled = play.disabled = true;
        message.textContent = form.querySelector("[data-test-result]").textContent = "";
        if (await sync() && dialog.open) group.disabled = play.disabled = false;
    }
    panel.querySelector("[data-open-sounds]").addEventListener("click", open);
    form.querySelector("[data-close]").addEventListener("click", () => { if (!saving) dialog.close(); });
    dialog.addEventListener("cancel", e => { if (saving) e.preventDefault(); });
    dialog.addEventListener("close", () => {
        stopTest();
        if (settings) render(settings, true);
        window.dttIdle.update();
    });
    form.addEventListener("submit", async event => {
        event.preventDefault();
        if (group.disabled) return;
        stopTest();
        reading?.abort();
        reading = null;
        const body = new URLSearchParams({ alarm: fields.alarm.checked, speech: fields.speech.checked });
        for (const slider of sliders) body.set(slider.name, slider.value);
        saving = group.disabled = true;
        try {
            const response = await window.dttSession.write(dialog.dataset.url, { method: "POST", body });
            if (!response.ok) throw new Error();
            const data = await response.json();
            render(data, true);
            publishSettings(data);
            message.textContent = dialog.dataset.saved;
        } catch (error) {
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error, form);
            else message.textContent = dialog.dataset.error;
        } finally {
            saving = group.disabled = false;
        }
    });

    // Music belongs to the tab that started it. Expire a crashed tab's mute without changing timer state.
    function publish(value) {
        try {
            if (value) localStorage.setItem(key, JSON.stringify({ tab, until: Date.now() + 90000 }));
            else localStorage.removeItem(key);
        } catch { /* Local playback still works. */ }
    }
    function sharedOwner() {
        try {
            const current = JSON.parse(localStorage.getItem(key));
            return current?.until > Date.now() ? current.tab : null;
        } catch { return owner; }
    }
    function setOwner(value) {
        if (value === owner) return;
        if (value !== tab) {
            pending?.abort();
            pending = null;
            player.pause();
            player.removeAttribute("src");
            player.load();
            track.textContent = "";
        }
        owner = value;
        for (const button of stops) button.hidden = !owner;
        play.hidden = owner === tab;
        next.hidden = owner !== tab;
        document.dispatchEvent(new Event("dtt-music-changed"));
    }
    function stop() {
        publish(false);
        setOwner(null);
    }
    function failed() {
        if (owner !== tab) return;
        stop();
        track.textContent = dialog.dataset.empty;
        if (!dialog.open) {
            musicError.hidden = false;
            errorTimeout = setTimeout(() => { musicError.hidden = true; }, 8000);
        }
    }
    async function shuffle() {
        clearTimeout(errorTimeout);
        musicError.hidden = true;
        pending?.abort();
        const request = pending = new AbortController();
        publish(true);
        setOwner(tab);
        player.pause();
        next.disabled = true;
        track.textContent = "…";
        try {
            const url = new URL(dialog.dataset.music, location.href);
            if (previous) url.searchParams.set("previous", previous);
            const response = await fetch(url, { cache: "no-store", signal: request.signal, redirect: "error" });
            if (!response.ok) throw new Error();
            const choice = await response.json();
            if (request.signal.aborted || owner !== tab) return;
            previous = choice.key;
            url.searchParams.delete("previous");
            url.searchParams.set("track", choice.key);
            track.textContent = choice.name;
            player.src = url.href;
            await player.play();
        } catch {
            if (!request.signal.aborted) failed();
        } finally {
            if (request === pending) next.disabled = false;
        }
    }
    play.addEventListener("click", shuffle);
    next.addEventListener("click", shuffle);
    player.addEventListener("ended", () => { if (owner === tab) void shuffle(); });
    player.addEventListener("error", failed);
    for (const button of stops) button.addEventListener("click", stop);
    window.dttMusic = { get active() { return Boolean(owner); } };
    window.addEventListener("storage", event => {
        if (event.key === key) setOwner(sharedOwner());
        if (event.key === remote && event.newValue) {
            lastSync = 0;
            void sync(true);
        }
        if (event.key === previewKey) {
            remoteTestUntil = remoteTest();
            window.dttIdle?.update();
        }
    });
    window.addEventListener("pagehide", () => {
        stopTest();
        if (owner === tab && sharedOwner() === tab) stop();
    });
    window.addEventListener("pageshow", () => setOwner(sharedOwner()));
    setInterval(() => {
        if (owner === tab && sharedOwner() === tab) publish(true);
        else if (owner) setOwner(sharedOwner());
    }, 15000);
    setOwner(sharedOwner());
})();
