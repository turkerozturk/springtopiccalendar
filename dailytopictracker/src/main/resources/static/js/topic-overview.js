(() => {
    const content = document.getElementById("topicInfoContent");
    if (!content) return;
    function status(text, error = false) {
        const message = document.createElement("p");
        message.className = error ? "alert alert-danger mb-0" : "text-body-secondary mb-0";
        message.setAttribute("role", error ? "alert" : "status");
        message.textContent = text;
        content.replaceChildren(message);
    }
    document.addEventListener("htmx:beforeRequest", event => {
        if (event.detail.target === content) status("Loading overview…");
    });
    document.addEventListener("htmx:afterRequest", event => {
        if (event.detail.target === content && event.detail.failed && event.detail.xhr.status !== 0) {
            status("Could not load this topic. Close the overview and try again.", true);
        }
    });
    document.addEventListener("htmx:sendError", event => {
        if (event.detail.target === content) status("Could not connect to load this topic. Try again.", true);
    });
})();
