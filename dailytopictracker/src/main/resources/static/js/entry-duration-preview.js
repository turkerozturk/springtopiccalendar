(() => {
    const input = document.getElementById("durationSeconds");
    const output = document.getElementById("entry-duration-preview");
    if (!input || !output) return;

    function render() {
        if (!/^\d+$/.test(input.value)) {
            output.value = "—";
            return;
        }
        const seconds = BigInt(input.value);
        output.value = [seconds / 3600n, seconds / 60n % 60n, seconds % 60n]
            .map(part => String(part).padStart(2, "0")).join(":");
    }

    for (const button of document.querySelectorAll("[data-duration-minutes]")) {
        button.addEventListener("click", () => {
            if (input.disabled || input.readOnly) return;
            const current = /^\d+$/.test(input.value) ? BigInt(input.value) : 0n;
            const seconds = current + BigInt(button.dataset.durationMinutes) * 60n;
            input.value = String(seconds < 0n ? 0n : seconds > 9223372036854775807n ? 9223372036854775807n : seconds);
            input.dispatchEvent(new Event("input", { bubbles: true }));
        });
    }
    input.addEventListener("input", render);
    document.addEventListener("entry-split-saved", () => queueMicrotask(render));
    document.addEventListener("idle-time-saved", () => queueMicrotask(render));
    document.addEventListener("stopwatch-saved", () => queueMicrotask(render));
    render();
})();
