(() => {
    const fold = text => text.toLowerCase().normalize("NFD").replace(/\p{M}/gu, "").replaceAll("\u0131", "i");
    const labels = new WeakMap();

    // Options can arrive after the user has already started typing.
    function apply(select, query, fallback = "", exclude = null) {
        const terms = fold(query.trim()).split(/\s+/);
        const selected = select.value;
        let matches = 0, retained = false;
        for (const option of select.options) {
            let label = labels.get(option);
            if (label == null) {
                label = fold(option.textContent);
                labels.set(option, label);
            }
            const included = option.value !== exclude &&
                (option.value === fallback || terms.every(term => label.includes(term)));
            option.disabled = option.hidden = !included;
            if (included && option.value === selected) retained = true;
            if (included && option.value !== fallback) matches++;
        }
        // Never submit a hidden choice or implicitly select the first result.
        select.value = retained ? selected : fallback;
        return matches;
    }

    function bind(input, select, update) {
        input.addEventListener("input", update);
        input.addEventListener("keydown", event => {
            if (!event.isComposing && (event.key === "Enter" || event.key === "ArrowDown")) {
                event.preventDefault();
                select.focus();
            }
        });
    }

    if (typeof document === "undefined") module.exports = { fold, apply, bind };
    else window.dttSelectFilter = { fold, apply, bind };
})();
