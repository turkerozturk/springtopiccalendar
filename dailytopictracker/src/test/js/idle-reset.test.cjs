const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const root = path.join(__dirname, "../../main/resources");

async function clock(accept, success, mobileCredit = false) {
    const children = new Map();
    const panel = {
        dataset: { url: "/entry-timers/idle", scope: "active", minutes: 10 },
        toggleAttribute() {},
        querySelector(key) {
            if (!children.has(key)) children.set(key, {
                dataset: {}, hidden: true,
                addEventListener(type, listener) { this[type] = listener; }
            });
            return children.get(key);
        }
    };
    const reset = panel.querySelector("[data-idle-reset]");
    reset.dataset = { confirm: "Reset {time}?", failure: "Changed" };
    const requests = [], alerts = [], confirmations = [];
    let since = 10000;
    const state = () => ({ since, serverNow: 71000, nextBoundary: 500000 });
    const window = {
        addEventListener() {},
        dttDuration: seconds => String(seconds),
        confirm: text => { confirmations.push(text); return accept; },
        alert: text => alerts.push(text),
        dttSession: {
            async write(url, options) {
                requests.push([url, options.method, options.body.get("since")]);
                since = success ? 71000 : 61000;
                return { ok: success, json: async () => state() };
            }
        }
    };
    vm.runInNewContext(fs.readFileSync(path.join(root, "static/js/idle-clock.js"), "utf8"), {
        window, document: {
            getElementById: key => key === "dtt-idle" ? panel : null,
            addEventListener() {}, dispatchEvent() {}
        },
        setInterval() {}, performance: { now: () => 0 }, Event, AbortSignal, URLSearchParams,
        fetch: async () => ({ ok: true, json: async () => state() })
    });
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(reset.disabled, false);
    if (mobileCredit) {
        let selected;
        window.dttTopicFinder = { open(claim) { selected = claim; } };
        since = 54000;
        await panel.querySelector("[data-idle-add]").click();
        assert.equal(panel.querySelector("[data-idle-shift]").hidden, false);
        return selected;
    }
    await reset.click();
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(confirmations, ["Reset 61?"]);
    return { requests, alerts, claim: window.dttIdle.capture() };
}

test("cancel keeps the idle interval, confirmation writes only its starting timestamp", async () => {
    const cancelled = await clock(false, true);
    assert.deepEqual(cancelled.requests, []);
    assert.equal(cancelled.claim.since, 10000);
    const confirmed = await clock(true, true);
    assert.deepEqual(confirmed.requests, [["/entry-timers/idle/reset", "POST", "10000"]]);
    assert.equal(confirmed.claim, null);
    const template = fs.readFileSync(path.join(root, "templates/fragments/idle-clock.html"), "utf8");
    assert.match(template, /data-idle-reset[^]*?<\/button>\s*<a th:href="@\{\/idle-history\}"/);
});

test("stale tab refreshes and never resets the new interval automatically", async () => {
    const stale = await clock(true, false);
    assert.equal(stale.claim.since, 61000);
    assert.equal(stale.requests.length, 1);
    assert.deepEqual(stale.alerts, ["Changed"]);
});

test("an idle credit on a phone is reflected before opening the topic picker", async () => {
    const selected = await clock(false, false, true);
    assert.equal(selected.since, 54000);
    assert.equal(selected.through - selected.since, 17000);
});
