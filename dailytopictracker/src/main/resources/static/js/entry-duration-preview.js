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

    input.addEventListener("input", render);
    document.addEventListener("stopwatch-saved", () => queueMicrotask(render));
    render();
})();
