(() => {
    const table = document.getElementById("pivot-table");
    const mode = document.getElementById("tracker-move-mode");
    const status = document.getElementById("tracker-move-status");
    if (!table || !mode) return;
    const alert = document.getElementById("tracker-move-alert");
    const alertMessage = document.getElementById("tracker-move-alert-message");

    let drag;
    let ignoreClick = false;
    let noticeTimer;

    function announce(text, blocking = false) {
        clearTimeout(noticeTimer);
        if (blocking) {
            status.hidden = true;
            alertMessage.textContent = text;
            if (!alert.open) alert.showModal();
            return;
        }
        status.textContent = text;
        status.hidden = false;
        noticeTimer = setTimeout(() => { status.hidden = true; }, 5500);
    }

    const cellAt = (x, y) => {
        const cell = document.elementFromPoint(x, y)?.closest(".pivot-table-entry-cell");
        return cell && table.contains(cell) ? cell : null;
    };

    mode.hidden = false;
    mode.addEventListener("click", () => {
        const enabled = table.classList.toggle("tracker-touch-move");
        mode.setAttribute("aria-pressed", String(enabled));
        if (enabled) announce("Drag an occupied cell to an empty cell.");
    });

    document.addEventListener("pointerdown", () => { ignoreClick = false; }, true);
    table.addEventListener("pointerdown", event => {
        if (drag || !event.isPrimary || event.button !== 0
                || (event.pointerType === "touch" && !table.classList.contains("tracker-touch-move"))) return;
        const source = event.target.closest(".pivot-table-entry-cell[data-entry-id]");
        if (!source || !["0", "1", "2"].includes(source.dataset.oldStatus)) return;
        drag = { source, id: event.pointerId, x: event.clientX, y: event.clientY, started: false, target: null };
    });

    window.addEventListener("pointermove", event => {
        if (!drag || event.pointerId !== drag.id) return;
        if (!drag.started) {
            if (Math.hypot(event.clientX - drag.x, event.clientY - drag.y) < 6) return;
            drag.started = true;
            ignoreClick = true;
            drag.source.classList.add("tracker-move-source");
            table.setPointerCapture(event.pointerId);
        }
        const cell = cellAt(event.clientX, event.clientY);
        const target = cell === drag.source ? null : cell;
        if (target !== drag.target) {
            clearTarget();
            drag.target = target;
            if (target) target.classList.add(target.hasAttribute("data-entry-id") ? "tracker-move-blocked" : "tracker-move-target");
        }
    });

    function clearTarget() {
        drag.target?.classList.remove("tracker-move-blocked", "tracker-move-target");
    }

    function finish(event, cancelled) {
        if (!drag || event.pointerId !== drag.id) return;
        const { source, started } = drag;
        const target = cancelled || !started ? null : cellAt(event.clientX, event.clientY);
        clearTarget();
        source.classList.remove("tracker-move-source");
        drag = null;
        if (!target || target === source) return;
        if (target.hasAttribute("data-entry-id")) {
            announce("This cell already contains an entry.", true);
            return;
        }
        table.dispatchEvent(new CustomEvent("tracker-move-request", { detail: { source, target, announce } }));
    }

    window.addEventListener("pointerup", event => finish(event, false));
    window.addEventListener("pointercancel", event => finish(event, true));
    table.addEventListener("lostpointercapture", event => {
        // Touch initially captures to the pressed element before capture transfers to the table.
        if (event.target === table) finish(event, true);
    });
    table.addEventListener("click", event => {
        if (!ignoreClick || event.detail === 0) return;
        ignoreClick = false;
        event.preventDefault();
        event.stopImmediatePropagation();
    }, true);
    table.addEventListener("dragstart", event => {
        if (event.target.closest(".pivot-table-entry-cell")) event.preventDefault();
    });
})();
