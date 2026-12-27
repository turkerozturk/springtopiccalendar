document.addEventListener("DOMContentLoaded", async () => {
    const form = document.querySelector("form.entry-form-card");
    if (!form || !window.dttEntryDrafts) return;
    const byId = id => document.getElementById(id);
    const editor = byId("note_content");
    const date = byId("entry-date");
    const category = byId("categoryFilter");
    const topic = form.elements.namedItem("topic.id");
    const links = byId("entry-link-pending");
    const context = form.querySelector("[data-context-picker]").contextPicker;
    const duration = byId("durationSeconds");
    const count = byId("durationCount");
    const unlink = [...form.querySelectorAll('[name="unlinkEventIds"]')];
    const key = window.dttEntryDrafts.keyFor(form.elements.namedItem("id").value, topic?.value, date.value);
    const controls = form.querySelector("fieldset");
    let draft;
    function snapshot() {
        const data = {
            note: editor.dttCodeMirror?.getValue() ?? editor.value,
            status: Number(form.elements.namedItem("status").value),
            date: date.value, duration: duration.value, count: count.value,
            context: context.snapshot(),
            links: [...links.children].map(li => ({ entryId: li.dataset.entryId, label: li.querySelector("span").textContent })),
            unlink: unlink.filter(box => box.checked).map(box => box.value)
        };
        if (category) data.target = { category: category.value, topic: topic.value, search: byId("topicSearch").value };
        if (byId("move-time-policy")) data.policy = byId("move-time-policy").value;
        return data;
    }

    async function apply(data) {
        if ("note" in data) {
            if (editor.dttCodeMirror) editor.dttCodeMirror.setValue(data.note);
            else editor.value = data.note;
        }
        if ("status" in data) form.elements.namedItem("status").value = String(data.status ?? 0);
        if ("date" in data) {
            date.value = data.date;
            date.dispatchEvent(new Event("input"));
            date.dispatchEvent(new Event("change"));
        }
        if ("duration" in data) {
            duration.value = data.duration;
            duration.dispatchEvent(new Event("input"));
        }
        if ("count" in data) count.value = data.count;
        if ("policy" in data) byId("move-time-policy").value = data.policy;
        if ("context" in data) context.restore(data.context);
        if (data.links) links.dispatchEvent(new CustomEvent("restore-entry-links", { detail: data.links }));
        if (data.unlink) for (const box of unlink) box.checked = data.unlink.includes(box.value);
        if (data.target) {
            const chosen = data.target;
            byId("topicSearch").value = chosen.search;
            if (chosen.category !== category.value) {
                category.value = chosen.category;
                if (!category.value || !await loadTopicsByCategory(chosen.category)) throw new Error();
            } else filterTopics();
            topic.value = chosen.topic;
            if (topic.value !== chosen.topic) throw new Error();
        }
    }

    draft = window.dttEntryDrafts.bind(key, form.querySelector("[data-entry-draft]"), snapshot, apply, () => {
        controls.disabled = draft.blocked;
        editor.dttCodeMirror?.setOption("readOnly", draft.blocked);
    });
    await draft.start();
    editor.dttCodeMirror?.on("change", draft.capture);
    form.addEventListener("input", draft.capture);
    form.addEventListener("change", draft.capture);
    new MutationObserver(draft.capture).observe(links, { childList: true });
    for (const event of ["stopwatch-saved", "countdown-saved", "entry-split-saved", "idle-time-saved"]) {
        document.addEventListener(event, () => queueMicrotask(() => {
            draft.acknowledgeTime({ duration: duration.value, count: count.value });
        }));
    }
    form.addEventListener("submit", event => {
        if (draft.blocked) {
            event.preventDefault();
            return;
        }
        // The protected form checks its CSRF token before the second, authorized submission.
        if (!event.defaultPrevented) form.elements.namedItem("entryDraftToken").value = draft.submit();
    });
    window.addEventListener("pagehide", draft.capture);
    window.addEventListener("pageshow", event => {
        if (event.persisted) location.reload();
    });
});
