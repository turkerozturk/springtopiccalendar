(() => {
    const modal = document.getElementById("statusModal");
    const editor = document.getElementById("move-editor");
    if (!modal || !editor) return;
    const open = modal.querySelector("[data-plan-open]");
    const summary = modal.querySelector("[data-plan-summary]");
    const form = editor.querySelector("form");
    const error = editor.querySelector("[data-error]");
    let state;

    function show(plan) {
        state.plan = plan;
        state.stale = false;
        summary.hidden = !plan.nextStep;
        summary.textContent = plan.nextStep ? "Next step: " + plan.nextStep : "";
        open.textContent = plan.purpose === "GENERAL" ? "Next step" : plan.purpose.toLowerCase() + " / Next step";
    }

    async function load(item) {
        open.disabled = true;
        try {
            const response = await fetch(item.url, { signal: item.abort.signal, cache: "no-store", redirect: "error" });
            if (!response.ok) throw new Error();
            const plan = await response.json();
            if (item === state) show(plan);
        } catch {
            if (item === state) open.textContent = "Retry next step";
        } finally {
            if (item === state) open.disabled = false;
        }
    }

    modal.addEventListener("tracker-topic-open", ({ detail }) => {
        state?.abort.abort();
        state = { url: editor.dataset.base + detail.topicId + "/move", abort: new AbortController() };
        editor.querySelector("h2").textContent = detail.title;
        open.textContent = "Next step";
        summary.hidden = true;
        load(state);
    });
    modal.addEventListener("hide.bs.modal", e => { if (editor.open) e.preventDefault(); });
    modal.addEventListener("hidden.bs.modal", () => {
        state?.abort.abort();
        state = null;
    });
    open.addEventListener("click", async () => {
        const item = state;
        if (!item.plan || item.stale) await load(item);
        if (item !== state || !item.plan || item.stale) return;
        for (const field of form.elements) {
            if (field.name) field.value = item.plan[field.name] ?? "";
        }
        error.textContent = "";
        editor.showModal();
        editor.scrollTop = 0;
        form.elements.nextStep.focus();
    });
    const dirty = () => editor.open && [...new FormData(form)].some(([key, value]) =>
        String(state.plan[key] ?? "") !== value);
    const discard = () => !state.saving && (!dirty() || confirm("Discard this topic plan edit?"));
    editor.addEventListener("keydown", e => e.stopPropagation());
    editor.addEventListener("cancel", e => { if (!discard()) e.preventDefault(); });
    editor.querySelector("[data-cancel]").addEventListener("click", () => { if (discard()) editor.close(); });
    window.addEventListener("beforeunload", e => {
        if (state?.saving || dirty()) { e.preventDefault(); e.returnValue = ""; }
    });
    form.addEventListener("submit", async e => {
        e.preventDefault();
        if (state.saving) return;
        const body = new FormData(form);
        state.saving = true;
        form.querySelector("fieldset").disabled = form.querySelector("[type=submit]").disabled = true;
        error.textContent = "";
        try {
            const response = await window.dttSession.write(state.url, { method: "POST", body });
            if (response.status === 409) {
                error.textContent = "The plan changed in another tab. Copy your text, close and reopen the entry.";
                state.stale = true;
                return;
            }
            if (!response.ok) {
                error.textContent = "Check the minutes and time window. Minimum cannot exceed usual time.";
                return;
            }
            show(await response.json());
            editor.close();
        } catch (err) {
            if (err instanceof window.dttSession.SessionExpired) window.dttSession.notice(err, editor);
            else error.textContent = "Could not confirm the change. Your text is still here.";
        } finally {
            state.saving = false;
            form.querySelector("fieldset").disabled = form.querySelector("[type=submit]").disabled = false;
        }
    });
})();
