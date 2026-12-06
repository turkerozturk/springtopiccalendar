(() => {
    const form = document.getElementById("topic-edit-form");
    const draftKey = "dtt.topic-edit-draft:" + location.pathname + location.search;
    const draftFields = [...form.elements].filter(field =>
        (field.name && ["INPUT", "TEXTAREA", "SELECT"].includes(field.tagName)
            && (field.type !== "hidden" || ["baseDateMillisYmd", "endDateMillisYmd", "iconKey"].includes(field.name)))
        || field.type === "date");
    const initialIconKey = form.querySelector("[data-icon-value]")?.value;
    const fieldKey = field => field.name || field.id;

    let restored = false;
    try {
        const draft = JSON.parse(sessionStorage.getItem(draftKey));
        sessionStorage.removeItem(draftKey);
        if (draft) {
            for (const field of draftFields) {
                const value = draft[fieldKey(field)];
                if (typeof value === "boolean" && field.type === "checkbox") field.checked = value;
                if (typeof value === "string" && field.type !== "checkbox") field.value = value;
            }
            restored = true;
        }
    } catch {
        // The return link still works when session storage is unavailable.
    }
    for (const link of form.querySelectorAll("[data-topic-edit-detour]")) {
        link.addEventListener("click", event => {
            if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
            try {
                const values = draftFields.map(field => [fieldKey(field),
                    field.type === "checkbox" ? field.checked : field.dttCodeMirror?.getValue() ?? field.value]);
                sessionStorage.setItem(draftKey, JSON.stringify(Object.fromEntries(values)));
            } catch {
                // Continue to the tool even if the browser cannot keep a draft.
            }
        });
    }
    window.addEventListener("pageshow", event => {
        if (!event.persisted) return;
        try { sessionStorage.removeItem(draftKey); } catch { /* Browser already restored the form. */ }
    });
    if (restored) {
        form.querySelector("[data-topic-draft-restored]").hidden = false;
    }

    const fold = text => text.toLowerCase().normalize('NFD').replace(/\p{M}/gu, '').replace(/ı/g, 'i');

    function matches(text, query) {
        let from = 0;
        for (const character of query) {
            if (/\s/u.test(character)) continue;
            const position = text.indexOf(character, from);
            if (position === -1) return false;
            from = position + character.length;
        }
        return true;
    }

    function filterOptions(input, select) {
        const options = [...select.options].map(option => ({ option, name: fold(option.textContent) }));
        input.addEventListener('input', () => {
            const query = fold(input.value.trim());
            const selected = select.value;
            const visible = options.filter(({ option, name }) =>
                !option.value || option.value === selected || matches(name, query));
            select.replaceChildren(...visible.map(({ option }) => option));
            select.value = selected;
        });
    }

    filterOptions(document.getElementById('categoryFilter'), document.getElementById('category'));
    const image = document.getElementById('imageFileName');
    if (image) {
        filterOptions(document.getElementById('imageFilter'), image);
        const updatePreview = () => {
            const preview = document.getElementById('imagePreview');
            preview.src = image.selectedOptions[0]?.dataset.previewUrl || preview.dataset.defaultUrl;
        };
        image.addEventListener('change', updatePreview);
        if (restored) updatePreview();
    }

    const soundSelect = document.getElementById('topic-alarm-sound');
    if (soundSelect) {
        window.addEventListener('focus', async () => {
            try {
                const response = await fetch(soundSelect.dataset.optionsUrl);
                if (!response.ok) return;
                const sounds = await response.json();
                const selected = soundSelect.value;
                const choices = sounds.map(sound => new Option(sound, sound));
                if (selected && !sounds.includes(selected)) {
                    choices.unshift(new Option(selected + ' (missing, uses default)', selected));
                }
                soundSelect.replaceChildren(soundSelect.options[0], ...choices);
                soundSelect.value = selected;
            } catch {
                // Keep the options already available on the form.
            }
        });
    }

    for (const type of ['base', 'end']) {
        const picker = document.getElementById(type + 'DatePicker');
        const stored = document.getElementById(type + 'DateMillisYmd');
        picker.addEventListener('change', () => {
            const timestamp = new Date(picker.value + 'T00:00:00').getTime();
            stored.value = Number.isFinite(timestamp) ? String(timestamp) : '';
        });
        document.querySelector(`[data-clear-date="${type}"]`).addEventListener('click', () => {
            picker.value = '';
            stored.value = '';
            picker.dispatchEvent(new Event('input'));
        });
        document.querySelector(`[data-use-date="${type}"]`)?.addEventListener('click', event => {
            const timestamp = event.currentTarget.dataset.dateMillis;
            const date = new Date(Number(timestamp));
            const year = String(date.getFullYear()).padStart(4, '0');
            const month = String(date.getMonth() + 1).padStart(2, '0');
            const day = String(date.getDate()).padStart(2, '0');
            picker.value = `${year}-${month}-${day}`;
            stored.value = timestamp;
            picker.dispatchEvent(new Event('input'));
        });
    }

    if (restored) {
        document.addEventListener("DOMContentLoaded", () => {
            const icon = form.querySelector("[data-icon-value]");
            if (icon && icon.value !== initialIconKey) icon.dispatchEvent(new Event("change"));
        });
    }

    if (typeof EasyMDE !== 'function') return;

    function insertLink(editor, imageLink) {
        const cm = editor.codemirror;
        const selection = cm.getSelection();
        if (/^https?:\/\/\S+$/i.test(selection)) {
            cm.replaceSelection(imageLink ? `![](${selection})` : `<${selection}>`);
        } else {
            const start = cm.indexFromPos(cm.getCursor('from'));
            const label = selection.replace(/[\\[\]]/g, '\\$&');
            const prefix = `${imageLink ? '!' : ''}[${label}](`;
            cm.replaceSelection(prefix + 'https://)');
            cm.setSelection(cm.posFromIndex(start + prefix.length), cm.posFromIndex(start + prefix.length + 8));
        }
        cm.focus();
    }

    const editor = new EasyMDE({
        element: document.getElementById('description'),
        autoDownloadFontAwesome: false,
        spellChecker: false,
        forceSync: true,
        minHeight: '15rem',
        renderingConfig: { singleLineBreaks: false, markedOptions: { sanitize: true } },
        toolbar: [
            'bold', 'italic', 'heading', '|', 'quote', 'unordered-list', 'ordered-list', '|',
            { name: 'link', action: editor => insertLink(editor, false), className: 'fa fa-link', title: 'Insert link' },
            { name: 'image', action: editor => insertLink(editor, true), className: 'fa fa-image', title: 'Insert image' },
            'preview', 'fullscreen', '|', 'guide'
        ]
    });
    const cm = editor.codemirror;
    document.getElementById('description').dttCodeMirror = cm;
    const input = cm.getInputField();
    input.setAttribute('aria-label', 'Description (Markdown)');
    const shortcuts = cm.getOption('extraKeys');
    cm.setOption('extraKeys', { ...shortcuts, Tab: false, 'Shift-Tab': false });
})();
