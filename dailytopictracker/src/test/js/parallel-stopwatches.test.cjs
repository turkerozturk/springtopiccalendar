const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const path = require("node:path");
const fs = require("node:fs");

class Element extends EventTarget {
    dataset = {};
    children = [];
    checked = false;
    setAttribute() {}
    querySelectorAll() { return []; }
    append(...items) { this.children.push(...items); }
    replaceChildren(...items) { this.children = items; }
    querySelector(key) { return this[key] ??= new Element(); }
    toggle() { this.checked = !this.checked; this.dispatchEvent(new Event("change")); }
}

const settle = () => new Promise(resolve => setImmediate(resolve));
async function setup() {
    const panel = new Element(), document = new Element(), window = new Element(), settings = new Map();
    let poll, running = [], sent;
    panel.dataset = { scope: "demo", url: "/entry-timers", parallel: "Parallel", passive: "Display only" };
    const options = document.querySelector("[data-timer-options]");
    const button = document.querySelector("[data-cell-stopwatch]");
    document.getElementById = () => panel;
    document.createElement = () => new Element();
    window.dttSession = {
        async write(url, options) {
            sent = JSON.parse(options.body);
            const row = { ...sent, topicId: 5, startedAt: Date.now(), keepIdle: sent.parallel || sent.keepIdle };
            return { ok: true, json: async () => row };
        }
    };
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, "../../main/resources/static/js/stopwatches.js"), "utf8"), {
        document, window, crypto, Event, CustomEvent,
        fetch: async () => ({ ok: true, json: async () => running }),
        setInterval: (action, delay) => { if (delay === 10000) poll = action; },
        localStorage: {
            setItem: (k, v) => settings.set(k, v), getItem: k => settings.get(k), removeItem: k => settings.delete(k)
        }
    });
    await settle();
    const select = id => window.dttStopwatches.setEntry({ topicId: id, entryId: id });
    select(5);
    return { panel, button, select, sent: () => sent, refresh: values => { running = values; poll(); },
        parallel: options.querySelector("[data-stopwatch-parallel]"),
        passive: options.querySelector("[data-timer-keep-idle]") };
}

test("parallel is remembered per topic, distinct from display-only and default recording", async () => {
    const ui = await setup();
    assert.equal(ui.parallel.checked, false);
    ui.passive.toggle();
    ui.parallel.toggle();
    assert.equal(ui.passive.checked, false);
    ui.select(2);
    assert.equal(ui.parallel.checked, false);
    ui.select(5);
    assert.equal(ui.parallel.checked, true);
    ui.button.dispatchEvent(new Event("click"));
    await settle();
    assert.equal(ui.sent().parallel, true);
    assert.equal(ui.sent().keepIdle, false);
    assert.equal(ui.parallel.disabled, true);
    assert.equal(ui.passive.checked, false);
});

test("a phone can start multiple timers and stop them while a silent browser stays open", async () => {
    const ui = await setup();
    assert.equal(ui.panel.hidden, true);
    ui.refresh([5, 6, 7].map(id => ({ runId: String(id), entryId: id, keepIdle: true, parallel: true, startedAt: Date.now() })));
    await settle();
    assert.equal(ui.panel.hidden, false);
    assert.equal(ui.panel.querySelector("[data-stopwatch-list]").children.length, 3);
    assert.equal(ui.button.textContent, "Stop stopwatch");
    ui.refresh([]);
    await settle();
    assert.equal(ui.panel.hidden, true);
    assert.equal(ui.button.textContent, "Start stopwatch");
});
