(() => {
    const root = document.getElementById("exchange");
    const d = root.dataset;
    const result = root.querySelector("#result");
    const shared = root.querySelector("#shared");
    const headers = { "X-DTT-Database": d.database };
    const message = root.querySelector("#message");
    const file = root.querySelector("#file");
    let busy = false;
    class Problem extends Error {}

    async function task(work) {
        if (busy) return;
        busy = true;
        result.className = "";
        result.textContent = d.busy;
        root.querySelectorAll("button").forEach(b => b.disabled = true);
        try {
            result.textContent = (await work()) || "";
        } catch (error) {
            result.className = "text-danger";
            result.textContent = error instanceof Problem ? error.message : d.error;
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error, root);
        } finally {
            busy = false;
            root.querySelectorAll("button").forEach(b => b.disabled = false);
        }
    }

    async function request(path, body, type) {
        const response = body === undefined
            ? await fetch(d.url + path, { headers, cache: "no-store", redirect: "error" })
            : await window.dttSession.write(d.url + path, {
                method: "POST", headers: { ...headers, "Content-Type": type }, body
            });
        if (response.status === 413) throw new Problem(d.large);
        const reason = response.headers.get("X-DTT-Transfer-Error");
        if (!response.ok && reason) throw new Problem(reason === "file-name" ? d.invalid : d.length);
        if (!response.ok) throw new Error();
        return response.json();
    }

    function action(label, work) {
        const b = document.createElement("button");
        b.type = "button";
        b.className = "btn btn-outline-secondary btn-sm ms-2";
        b.textContent = label;
        b.onclick = () => task(work);
        return b;
    }

    async function refresh() {
        const items = await request("");
        shared.replaceChildren();
        if (!items.length) shared.textContent = d.empty;
        for (const item of items) {
            const path = "/" + encodeURIComponent(item.id);
            const row = document.createElement("div");
            row.className = "list-group-item text-break";
            const info = document.createElement("small");
            info.textContent = new Date(item.created).toLocaleString() + " · " + item.size.toLocaleString() + " B";
            row.append(info);
            if (item.name) {
                const link = document.createElement("a");
                link.href = d.url + path + "/file?db=" + encodeURIComponent(d.database);
                link.textContent = d.download + " · " + item.name;
                link.className = "ms-2";
                row.append(link);
                if (/\.(txt|zip)$/i.test(item.name)) {
                    const go = document.createElement("a");
                    go.className = "btn btn-outline-success btn-sm ms-2";
                    go.textContent = d.import;
                    go.href = d.wa + "?source=" + encodeURIComponent(item.id);
                    row.append(go);
                }
            } else {
                const text = document.createElement("textarea");
                text.className = "form-control mt-2";
                text.rows = 5;
                text.hidden = true;
                text.readOnly = true;
                text.setAttribute("aria-label", d.open);
                row.append(action(d.open, async () => {
                    if (text.hidden) text.value = (await request(path + "/text")).text;
                    text.hidden = !text.hidden;
                    if (!text.hidden) text.select();
                    else text.value = "";
                }), text);
            }
            row.append(action(d.delete, async () => {
                if (!window.confirm(d.confirm)) return;
                await request(path + "/delete", "", "text/plain");
                await refresh();
            }));
            shared.append(row);
        }
    }

    root.querySelector("#send").onclick = () => task(async () => {
        const text = message.value;
        if (!text.trim() || new Blob([text]).size > 65536) throw new Error();
        await request("/text", text, "text/plain;charset=UTF-8");
        if (message.value === text) message.value = "";
        await refresh();
        return d.ok;
    });
    root.querySelector("#transfer-limit").onsubmit = event => {
        event.preventDefault();
        task(async () => {
            const field = root.querySelector("#max-mib");
            const response = await window.dttSession.write(d.limitUrl + "?mib=" + field.valueAsNumber,
                {method:"POST", headers});
            if (!response.ok) throw new Error();
            const limit = await response.json();
            d.limit = field.value = root.querySelector("#limit-label").textContent = String(limit);
            return d.ok;
        });
    };
    root.querySelector("#upload").onclick = () => task(async () => {
        const f = file.files[0];
        if (!f?.size) throw new Problem(d.length);
        if (f.size > Number(d.limit) * 1024 * 1024) throw new Problem(d.large);
        await request("/file?name=" + encodeURIComponent(f.name), f, "application/octet-stream");
        if (file.files[0] === f) file.value = "";
        await refresh();
        return d.ok;
    });
    root.querySelector("#reload").onclick = () => task(refresh);
    void task(refresh);
})();
