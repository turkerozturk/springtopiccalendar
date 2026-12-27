(() => {
    const dialog = document.getElementById("idle-handoff");
    const open = document.querySelector("[data-idle-handoff]");
    if (!open || !dialog || dialog.dataset.bound) return;
    dialog.dataset.bound = "true";
    const d = dialog.dataset;
    const phones = dialog.querySelector("[data-phones]");
    const retry = dialog.querySelector("[data-retry]");
    const record = dialog.querySelector("[data-record]");
    const resume = dialog.querySelector("[data-use-end]");
    const end = dialog.querySelector("[data-end]");
    const output = dialog.querySelector("[data-result]");
    const elapsed = dialog.querySelector("[data-elapsed]");
    let generation = 0, timer, ticking, directory, readAt;

    const code = phone => phone.device.slice(0, 8).toUpperCase();
    const duration = since => window.dttDuration(Math.max(0,
        Math.floor((directory.clock.now + performance.now() - readAt - since) / 1000)));

    function stop() {
        clearTimeout(timer);
        clearInterval(ticking);
        return ++generation;
    }

    function finish(message, ok = false) {
        stop();
        output.textContent = message;
        output.className = "small fw-semibold mt-2 " + (ok ? "text-success" : "text-danger");
        retry.hidden = false;
        phones.replaceChildren();
        void window.dttIdle.refresh();
    }

    async function get(path) {
        const response = await fetch(d.url + path, {
            redirect: "error", cache: "no-store", signal: AbortSignal.timeout(5000)
        });
        if (!response.ok) throw new Error();
        return response.json();
    }

    function tick() {
        if (!directory?.clock.since) return;
        elapsed.textContent = duration(directory.clock.since);
        for (const phone of directory.phones) {
            const btn = phones.querySelector('[data-device="' + CSS.escape(phone.device) + '"]');
            if (!btn) continue;
            const aligned = phone.shared && phone.since === directory.clock.since;
            btn.disabled = aligned;
            btn.classList.toggle("btn-outline-success", aligned);
            btn.classList.toggle("btn-outline-primary", !aligned);
            const action = aligned ? "✓ " + d.aligned : phone.shared ? d.following + " · " + d.send : d.send;
            btn.textContent = action + " · " + code(phone) + " · " + duration(phone.since);
        }
    }

    function startLabel(clock) {
        try {
            return new Intl.DateTimeFormat(document.documentElement.lang || undefined, {
                timeZone: clock.zone, dateStyle: "short", timeStyle: "medium", hourCycle: "h23"
            }).format(clock.since) + " · " + clock.zone;
        } catch {
            // A Java zone or fixed offset may be unknown to this browser.
            return new Date(clock.since).toISOString();
        }
    }

    async function load(version) {
        try {
            const data = await get("");
            if (version !== generation) return;
            directory = data;
            readAt = performance.now();
            const clock = data.clock;
            if (clock.since == null) return finish(d.declined);
            dialog.querySelector("[data-start]").textContent = startLabel(clock);
            elapsed.textContent = duration(clock.since);
            record.hidden = !clock.recordedUntil;
            if (!record.hidden) end.textContent = startLabel({ ...clock, since: clock.recordedUntil });
            if (clock.since < clock.recordedUntil) {
                resume.hidden = clock.recordedUntil > clock.now;
                return finish(d.overlap);
            }
            output.textContent = data.phones.length ? "" : d.none;
            const ids = data.phones.map(phone => phone.device).join(",");
            if (ids !== Array.from(phones.children, b => b.dataset.device).join(",")) {
                phones.replaceChildren();
                for (const phone of data.phones) {
                    const button = document.createElement("button");
                    button.type = "button";
                    button.className = "btn btn-outline-primary";
                    button.dataset.device = phone.device;
                    button.onclick = () => send(phone.device);
                    phones.append(button);
                }
            }
            tick();
            timer = setTimeout(() => load(version), 3000);
        } catch {
            if (version === generation) finish(d.error);
        }
    }

    async function send(device) {
        const phone = directory.phones.find(p => p.device === device);
        if (!phone || !window.confirm(d.confirm.replace("{phone}", code(phone))
            .replace("{old}", duration(phone.since)).replace("{new}", duration(directory.clock.since)))) return;
        const version = stop();
        phones.replaceChildren();
        output.textContent = d.waiting;
        try {
            const response = await window.dttSession.write(d.url, {
                method: "POST", headers: { "Content-Type": "application/json" },
                signal: AbortSignal.timeout(6000),
                body: JSON.stringify({ device, database: directory.database, phoneSince: phone.since,
                    webSince: directory.clock.since })
            });
            if (version !== generation) return;
            if (response.status === 422) return finish(d.overlap);
            if (response.status === 409) return finish(d.declined);
            if (!response.ok) throw new Error();
            const result = await response.json();
            if (version === generation) await check(version, result.ticket);
        } catch {
            if (version === generation) finish(d.error);
        }
    }

    async function check(version, ticket) {
        try {
            const result = await get("/" + encodeURIComponent(ticket));
            if (version !== generation) return;
            if (result.outcome === "WAITING") timer = setTimeout(() => check(version, ticket), 1000);
            else if (result.outcome === "SAVED") finish(d.saved, true);
            else finish(result.outcome === "DECLINED" ? d.declined : d.expired);
        } catch {
            if (version === generation) finish(d.error);
        }
    }

    function refresh() {
        const version = stop();
        resume.hidden = record.hidden = true;
        retry.hidden = true;
        output.className = "small fw-semibold mt-2";
        output.textContent = "";
        elapsed.textContent = "…";
        dialog.querySelector("[data-start]").textContent = "";
        directory = null;
        phones.replaceChildren();
        ticking = setInterval(tick, 500);
        void load(version);
    }

    resume.addEventListener("click", async () => {
        if (!directory || !window.confirm(d.resume.replace("{end}", end.textContent))) return;
        const { database, clock } = directory;
        const version = stop();
        retry.hidden = resume.hidden = true;
        try {
            const response = await window.dttSession.write(d.url + "/resume", {
                method: "POST", headers: { "Content-Type": "application/json" },
                signal: AbortSignal.timeout(6000),
                body: JSON.stringify({ database, webSince: clock.since, recordedUntil: clock.recordedUntil })
            });
            if (version !== generation) return;
            if (response.status === 409) return finish(d.declined);
            if (!response.ok || (await response.json()).since !== clock.recordedUntil) throw new Error();
            await window.dttIdle.refresh();
            if (version !== generation) return;
            refresh();
            output.textContent = d.resumed;
            output.classList.add("text-success");
        } catch {
            if (version === generation) finish(d.error);
        }
    });

    open.addEventListener("click", () => { dialog.showModal(); refresh(); });
    retry.addEventListener("click", refresh);
    dialog.querySelector("[data-close]").addEventListener("click", () => dialog.close());
    dialog.addEventListener("close", stop);
})();
