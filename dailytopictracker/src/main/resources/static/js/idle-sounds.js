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

    function render(data) {
        settings = data;
        fields.alarm.checked = data.alarm;
        fields.speech.checked = data.speech;
        fields.speech.disabled = !data.speechAvailable;
        form.querySelector("[data-piper]").hidden = data.speechAvailable;
        for (const slider of sliders) slider.value = data[slider.name];
        volume();
        window.dttIdle?.configure(data);
    }

    async function open() {
        if (dialog.open) return;
        dialog.showModal();
        group.disabled = play.disabled = true;
        message.textContent = "";
        const request = reading = new AbortController();
        try {
            const response = await fetch(dialog.dataset.url, { cache: "no-store", redirect: "error", signal: request.signal });
            if (!response.ok) throw new Error();
            const data = await response.json();
            if (request.signal.aborted) return;
            render(data);
            group.disabled = play.disabled = false;
        } catch {
            if (!request.signal.aborted) message.textContent = dialog.dataset.error;
        }
    }
    panel.querySelector("[data-open-sounds]").addEventListener("click", open);
    form.querySelector("[data-close]").addEventListener("click", () => { if (!saving) dialog.close(); });
    dialog.addEventListener("cancel", e => { if (saving) e.preventDefault(); });
    dialog.addEventListener("close", () => {
        reading?.abort();
        if (settings) render(settings);
    });
    form.addEventListener("input", () => {
        volume();
        message.textContent = "";
    });
    form.addEventListener("submit", async event => {
        event.preventDefault();
        if (group.disabled) return;
        const body = new URLSearchParams({ alarm: fields.alarm.checked, speech: fields.speech.checked });
        for (const slider of sliders) body.set(slider.name, slider.value);
        saving = group.disabled = true;
        try {
            const response = await window.dttSession.write(dialog.dataset.url, { method: "POST", body });
            if (!response.ok) throw new Error();
            const data = await response.json();
            render(data);
            try { localStorage.setItem(remote, JSON.stringify({ data, at: Date.now() })); } catch {}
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
            const data = JSON.parse(event.newValue).data;
            if (!dialog.open) render(data);
            else { settings = data; window.dttIdle?.configure(data); }
        }
    });
    window.addEventListener("pagehide", () => {
        if (owner === tab && sharedOwner() === tab) stop();
    });
    window.addEventListener("pageshow", () => setOwner(sharedOwner()));
    setInterval(() => {
        if (owner === tab && sharedOwner() === tab) publish(true);
        else if (owner) setOwner(sharedOwner());
    }, 15000);
    setOwner(sharedOwner());
})();
