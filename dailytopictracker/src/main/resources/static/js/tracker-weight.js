(() => {
    const dialog = document.querySelector("#tracker-weight-dialog");
    const form = dialog.querySelector("form");
    const input = form.elements.weight;
    const submit = form.querySelector("button[type=submit]");
    const cancel = form.querySelector("[data-weight-cancel]");
    const error = form.querySelector("[data-weight-error]");
    const status = document.querySelector("#tracker-weight-status");
    let trigger;

    document.addEventListener("click", event => {
        const button = event.target.closest(".tracker-weight-trigger");
        if (!button) return;
        trigger = button;
        input.value = button.textContent.trim();
        dialog.querySelector("[data-weight-topic]").textContent = button.dataset.topicName;
        status.textContent = "";
        error.hidden = true;
        dialog.querySelector("[data-session-notice]")?.remove();
        dialog.showModal();
        input.focus();
        input.select();
    });

    cancel.addEventListener("click", () => dialog.close());
    dialog.addEventListener("cancel", event => {
        if (submit.disabled) event.preventDefault();
    });

    form.addEventListener("submit", async event => {
        event.preventDefault();
        const weight = input.valueAsNumber;
        submit.disabled = cancel.disabled = input.disabled = true;
        error.hidden = true;
        try {
            const response = await window.dttSession.write(trigger.dataset.weightUrl, {
                method: "POST",
                body: new URLSearchParams({ weight })
            });
            if (response.status !== 204) throw new Error();
            trigger.textContent = String(weight);
            trigger.dispatchEvent(new Event("tracker-weight-saved", { bubbles: true }));
            dialog.close();
            status.textContent = `Weight for ${trigger.dataset.topicName} saved.`;
            trigger.focus();
        } catch (failure) {
            if (failure instanceof window.dttSession.SessionExpired) {
                window.dttSession.notice(failure, dialog);
            } else {
                error.textContent = "Could not save the new weight.";
                error.hidden = false;
            }
        } finally {
            submit.disabled = cancel.disabled = input.disabled = false;
        }
    });
})();
