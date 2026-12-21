(() => {
    // Session-only, shared by the small tracker editor and the full entry form.
    // Store only explicitly changed fields so a timer update cannot be undone by restoring an old form.
    const scope = "dtt.entry-draft." + document.getElementById("dtt-stopwatches")?.dataset.scope + ".";
    const pending = scope + "submission";
    const verified = document.currentScript.dataset.savedEntry;
    const memory = new Map();
    let current;

    function read(key) {
        if (memory.has(key)) return memory.get(key);
        try { return JSON.parse(sessionStorage.getItem(key)); } catch { return null; }
    }
    function write(key, value) {
        try {
            if (value == null) sessionStorage.removeItem(key);
            else sessionStorage.setItem(key, JSON.stringify(value));
            memory.delete(key);
            return true;
        } catch {
            memory.set(key, value);
            return false;
        }
    }
    // Only the tab that submitted this revision has a matching token. Validation errors retain the draft.
    const submission = read(pending);
    if (verified && submission?.token === verified && submission.key?.startsWith(scope)) {
        if (read(submission.key)?.token === verified) write(submission.key, null);
        write(pending, null);
    }

    function keyFor(id, topic, date) {
        return scope + (id ? "edit." + id : "new." + (topic || "any") + "." + date);
    }
    const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);

    function bind(key, region, snapshot, apply, sync = () => {}) {
        const message = region.querySelector("[data-draft-message]");
        const discard = region.querySelector("[data-discard-draft]");
        const restore = region.querySelector("[data-restore-draft]");
        const initial = snapshot();
        const changes = read(key)?.changes ?? {};
        const keys = Object.keys(initial);
        const relevant = () => keys.filter(field => Object.hasOwn(changes, field));
        const fullOnly = () => Object.keys(changes).some(field => !keys.includes(field));
        let conflict = false, applying = false, persisted = true, submitting = false;

        function notice(text = "") {
            const extra = fullOnly();
            const dirty = relevant().length > 0;
            region.hidden = !text && !dirty && !extra && persisted;
            message.textContent = !persisted ? "Draft only in memory. Save before leaving." :
                text || (conflict ? "This entry changed since the draft was made. Choose which version to keep."
                    : (dirty ? "Unsaved draft in this tab." : "") + (extra ? " More changes in Edit entry." : ""));
            restore.hidden = !conflict;
            discard.hidden = !dirty;
            region.classList.toggle("text-danger", conflict || !persisted);
        }
        function store(token) {
            persisted = write(key, Object.keys(changes).length ? { changes, token } : null);
            notice();
        }
        function capture() {
            if (applying || submitting || conflict) return;
            const values = snapshot();
            for (const field of keys) {
                if (same(values[field], initial[field])) delete changes[field];
                else changes[field] = { from: initial[field], to: values[field] };
            }
            store();
        }
        async function restoreValues(useDraft) {
            if (applying) return;
            applying = true;
            sync();
            try {
                const fields = Object.fromEntries(relevant().map(field =>
                    [field, useDraft ? changes[field].to : initial[field]]));
                await apply(fields);
                conflict = false;
                for (const field of relevant()) changes[field].from = initial[field];
                if (!useDraft) for (const field of keys) delete changes[field];
                store();
            } catch {
                conflict = true;
                notice("Could not restore every field. Retry or discard the draft.");
            } finally {
                applying = false;
                sync();
            }
        }
        restore.onclick = () => void restoreValues(true);
        discard.onclick = () => {
            if (window.confirm("Discard this draft and use the saved entry values?")) void restoreValues(false);
        };
        const api = {
            capture,
            get blocked() { return conflict || applying; },
            get atRisk() { return !persisted && !submitting; },
            async start() {
                current = api;
                for (const field of relevant()) {
                    if (same(changes[field].to, initial[field])) delete changes[field];
                    else if (!same(changes[field].from, initial[field])
                        && !(field === "status" && changes[field].from == null && initial[field] === 0)) conflict = true;
                }
                if (relevant().length && !conflict) await restoreValues(true);
                else { notice(); sync(); }
            },
            acknowledgeTime(values) {
                for (const [key, value] of Object.entries(values)) {
                    if (!Object.hasOwn(changes, key)) initial[key] = value;
                }
            },
            submit() {
                capture();
                const token = Array.from(crypto.getRandomValues(new Uint8Array(16)),
                    b => b.toString(16).padStart(2, "0")).join("");
                submitting = true;
                store(token);
                write(pending, { key, token });
                return token;
            },
            finish(deleted = false, nextKey = null) {
                for (const field of Object.keys(changes)) {
                    if (deleted || keys.includes(field)) delete changes[field];
                }
                if (nextKey && Object.keys(changes).length) {
                    write(nextKey, { changes });
                    write(key, null);
                } else store();
                submitting = true;
            },
            detach() { if (current === api) current = null; }
        };
        return api;
    }
    window.addEventListener("beforeunload", event => {
        if (!current?.atRisk) return;
        event.preventDefault();
        event.returnValue = true;
    });
    window.dttEntryDrafts = { bind, keyFor };
})();
