(() => {
    const layout = document.querySelector(".custom-list-tracker");
    const splitter = document.getElementById("custom-list-splitter");
    const toggle = document.getElementById("custom-list-toggle");
    const desktop = window.matchMedia("(min-width: 768px)");
    const widthKey = "dtt.customList.split";
    const hiddenKey = "dtt.customList.treeHidden";
    const minimum = Number(splitter.getAttribute("aria-valuemin"));
    const maximum = Number(splitter.getAttribute("aria-valuemax"));
    let width = Number(splitter.getAttribute("aria-valuenow"));
    let desktopHidden = false;
    let mobileShown = false;

    function setWidth(percent) {
        width = Math.round(Math.min(maximum, Math.max(minimum, percent)));
        layout.style.setProperty("--custom-list-width", width + "%");
        splitter.setAttribute("aria-valuenow", String(width));
    }

    try {
        const saved = localStorage.getItem(widthKey);
        if (saved && Number.isFinite(Number(saved))) setWidth(Number(saved));
        desktopHidden = localStorage.getItem(hiddenKey) === "true";
    } catch {
        // The layout uses its defaults when storage is unavailable.
    }

    function remember(key, value) {
        try {
            localStorage.setItem(key, String(value));
        } catch {
            // Keep the choice for this page.
        }
    }

    function paintVisibility() {
        const shown = desktop.matches ? !desktopHidden : mobileShown;
        layout.toggleAttribute("data-tree-hidden", !shown);
        layout.toggleAttribute("data-tree-shown", shown);
        toggle.setAttribute("aria-expanded", String(shown));
        toggle.textContent = shown ? "Hide lists" : "Show lists";
    }

    toggle.hidden = false;
    paintVisibility();
    desktop.addEventListener("change", paintVisibility);
    toggle.addEventListener("click", () => {
        if (desktop.matches) {
            desktopHidden = !desktopHidden;
            remember(hiddenKey, desktopHidden);
        } else {
            mobileShown = !mobileShown;
        }
        paintVisibility();
    });

    splitter.addEventListener("pointerdown", event => {
        if (event.button !== 0) return;
        splitter.setPointerCapture(event.pointerId);
        layout.classList.add("is-resizing");
    });
    splitter.addEventListener("pointermove", event => {
        if (!splitter.hasPointerCapture(event.pointerId)) return;
        const box = layout.getBoundingClientRect();
        setWidth(100 * (event.clientX - box.left) / box.width);
    });
    splitter.addEventListener("lostpointercapture", () => {
        layout.classList.remove("is-resizing");
        remember(widthKey, width);
    });
    splitter.addEventListener("keydown", event => {
        const values = { ArrowLeft: width - 3, ArrowRight: width + 3, Home: minimum, End: maximum };
        if (!Object.hasOwn(values, event.key)) return;
        event.preventDefault();
        setWidth(values[event.key]);
        remember(widthKey, width);
    });
})();
