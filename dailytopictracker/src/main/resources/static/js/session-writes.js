(() => {
    const tools = document.querySelector("[data-session-writes]");
    if (!tools || window.dttSession) return;

    class SessionExpired extends Error {}

    function notice(error, region) {
        const expired = error instanceof SessionExpired;
        const host = region ?? document.querySelector("dialog[open]") ?? document.body;
        let text = host.querySelector("[data-session-notice]");
        if (text) text.remove();
        text = document.createElement("div");
        text.className = "alert alert-warning d-flex flex-wrap gap-2 align-items-center shadow-sm";
        if (host === document.body) {
            text.classList.add("position-fixed", "top-0", "start-50", "translate-middle-x", "mt-2");
            text.style.zIndex = 1090;
        }
        text.dataset.sessionNotice = "";
        text.setAttribute("role", "alert");
        text.append(expired
            ? "Your session expired. Sign in in another tab, then try the same action here."
            : "Could not check your session. Your page is still open. Try again when connected.");
        if (expired) {
            const login = document.createElement("a");
            login.href = tools.dataset.login;
            login.target = "_blank";
            login.rel = "noopener";
            login.className = "btn btn-sm btn-primary";
            login.textContent = "Sign in";
            text.append(login);
        }
        const close = document.createElement("button");
        close.type = "button";
        close.className = "btn-close ms-auto";
        close.setAttribute("aria-label", "Dismiss");
        close.addEventListener("click", () => text.remove());
        text.append(close);
        host.prepend(text);
    }

    async function token() {
        const response = await fetch(tools.dataset.token, { redirect: "manual", cache: "no-store" });
        if (response.type === "opaqueredirect" || response.status === 401 || response.status === 403) throw new SessionExpired();
        if (!response.ok) throw new Error("Could not check session");
        return response.json();
    }

    async function write(url, options) {
        const csrf = await token();
        const headers = new Headers(options.headers);
        headers.set(csrf.header, csrf.token);
        const response = await fetch(url, { ...options, headers, redirect: "manual" });
        if (response.type === "opaqueredirect" || response.status === 401 || response.status === 403) throw new SessionExpired();
        return response;
    }

    window.dttSession = { SessionExpired, notice, write };

    document.querySelectorAll("form[data-session-protected]").forEach(form => {
        const entryDraft = form.matches(".entry-form-card");
        const key = "dtt.edit-draft:" + location.pathname + location.search;
        const fields = [...form.elements].filter(field =>
            (field.name || field.type === "date") && ["INPUT", "TEXTAREA", "SELECT"].includes(field.tagName)
            && field.type !== "file" && (field.type !== "hidden" || field.matches(
                '[data-icon-value], [name="baseDateMillisYmd"], [name="endDateMillisYmd"]')));
        function restore() {
            if (entryDraft && window.dttEntryDrafts) return;
            try {
                const draft = JSON.parse(sessionStorage.getItem(key));
                if (!draft) return;
                fields.forEach((field, index) => {
                    const saved = draft[index];
                    if (!saved || saved.name !== (field.name || field.id)) return;
                    if (field.type === "checkbox" || field.type === "radio") field.checked = saved.value;
                    else if (field.dttCodeMirror) field.dttCodeMirror.setValue(saved.value);
                    else field.value = saved.value;
                });
                for (const field of fields) {
                    if (field.matches("[data-icon-value], #imageFileName")) field.dispatchEvent(new Event("change"));
                    if (field.type === "date") field.dispatchEvent(new Event("input"));
                }
            } catch {
                // Session storage is optional. The open form still preserves its values.
            }
        }
        if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", restore, { once: true });
        else restore();

        let authorized = false;
        let checking = false;
        form.addEventListener("submit", async event => {
            if (authorized) return;
            event.preventDefault();
            if (checking) return;
            checking = true;
            try {
                const csrf = await token();
                let field = form.elements.namedItem(csrf.parameter);
                if (!field) {
                    field = document.createElement("input");
                    field.type = "hidden";
                    field.name = csrf.parameter;
                    form.append(field);
                }
                field.value = csrf.token;
                try { sessionStorage.removeItem(key); } catch {}
                form.querySelector("[data-session-notice]")?.remove();
                authorized = true;
                form.requestSubmit(event.submitter ?? undefined);
            } catch (error) {
                try {
                    if (!entryDraft || !window.dttEntryDrafts) sessionStorage.setItem(key, JSON.stringify(fields.map(field => ({
                        name: field.name || field.id,
                        value: field.type === "checkbox" || field.type === "radio" ? field.checked
                            : field.dttCodeMirror?.getValue() ?? field.value
                    }))));
                } catch {}
                notice(error, form);
            } finally {
                checking = false;
                authorized = false;
            }
        });
    });
})();
