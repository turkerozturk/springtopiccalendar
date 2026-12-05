document.querySelectorAll("[data-date-input][data-date-pattern]").forEach(output => {
    const input = document.getElementById(output.dataset.dateInput);
    if (!input) return;

    function update() {
        if (!input.value) {
            output.textContent = "";
            return;
        }
        const [yyyy, MM, dd] = input.value.split("-");
        const parts = { yyyy, MM, dd };
        output.textContent = output.dataset.datePattern.replace(/yyyy|MM|dd/g, part => parts[part]);
    }

    input.addEventListener("input", update);
    update();
});
