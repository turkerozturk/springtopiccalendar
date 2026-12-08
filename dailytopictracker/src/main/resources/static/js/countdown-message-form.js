document.querySelectorAll("[data-countdown-message-form]").forEach((form, index) => {
    const { kind, content } = form.elements;
    const folderOptions = form.querySelector("[data-folder-options]");
    const counter = form.querySelector("[data-message-limit]");
    counter.id = "countdown-message-limit-" + index;
    content.setAttribute("aria-describedby", counter.id);
    const number = new Intl.NumberFormat(document.documentElement.lang);

    function update() {
        folderOptions.classList.toggle("d-none", kind.value !== "AUDIO_FOLDER");
        const limit = Number(kind.value === "TEXT" ? form.dataset.textLimit : form.dataset.pathLimit);
        const remaining = limit - content.value.length;
        content.maxLength = limit;
        content.setCustomValidity(remaining < 0 ? "Shorten this value before saving." : "");
        counter.textContent = remaining < 0
            ? number.format(-remaining) + " characters over the limit"
            : number.format(remaining) + " of " + number.format(limit) + " characters remaining";
        counter.classList.toggle("text-danger", remaining < 0);
    }

    content.addEventListener("input", update);
    kind.addEventListener("change", update);
    update();
});

const playback = document.querySelector('select[name="duringPlayback"]');
if (playback) {
    const message = playback.form.elements.during;
    const shuffle = playback.querySelector('[value="SHUFFLE"]');
    function updatePlayback() {
        shuffle.disabled = message.selectedOptions[0]?.dataset.kind !== "AUDIO_FOLDER";
        if (shuffle.disabled && playback.value === "SHUFFLE") playback.value = "LOOP";
    }
    message.addEventListener("change", updatePlayback);
    updatePlayback();
}

const useDefaults = document.querySelector('input[name="useDefaults"]');
if (useDefaults) {
    const custom = document.getElementById("custom-countdown-messages");
    function updateCustomMessages() {
        custom.disabled = useDefaults.dataset.defaultsEnabled === "true" && useDefaults.checked;
    }
    useDefaults.addEventListener("change", updateCustomMessages);
    updateCustomMessages();
}
