(() => {
    const button = document.getElementById("home-switch");
    if (!button) return;
    const daily = document.getElementById("daily-view");
    const page = button.closest("main");
    const key = "dtt.home.daily." + document.getElementById("dtt-idle")?.dataset.scope;
    function show(enabled) {
        page.classList.toggle("daily-mode", enabled);
        daily.hidden = !enabled;
        button.setAttribute("aria-expanded", String(enabled));
        button.textContent = enabled ? "Full view" : "Daily view";
        if (!enabled) window.dispatchEvent(new Event("resize"));
    }
    button.hidden = false;
    try { if (localStorage.getItem(key) === "1") show(true); } catch { /* Standard view. */ }
    button.addEventListener("click", () => {
        show(daily.hidden);
        try { localStorage.setItem(key, daily.hidden ? "0" : "1"); } catch { /* Current page only. */ }
    });
})();
