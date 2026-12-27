const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const vm = require("node:vm");
const path = require("node:path");
const clock = fs.readFileSync(path.join(__dirname, "../../main/resources/static/js/idle-clock.js"), "utf8");
const tick = () => new Promise(resolve => setImmediate(resolve));

function fixture() {
    const played = [], stopped = [], elements = new Map();
    function element(key) {
        if (!elements.has(key)) elements.set(key, {
            dataset: {}, hidden: true, addEventListener(type, listener) { this[type] = listener; }
        });
        return elements.get(key);
    }
    const panel = {
        dataset: { url: "/idle", scope: "db", minutes: "1", alarm: "/melody", speech: "/tts" },
        toggleAttribute() {}, querySelector: element
    };
    const mute = element("[data-idle-mute]");
    mute.dataset = { mute: "Mute", unmute: "Resume" };
    const document = {
        getElementById: id => id === "dtt-idle" ? panel : null,
        addEventListener() {}, dispatchEvent() {}, hasFocus: () => true
    };
    const window = {
        addEventListener() {}, dttDuration: String,
        AudioContext: class {
            async resume() { this.state = "running"; }
            async decodeAudioData(url) { return url; }
            createGain() { return { gain: {}, disconnect() {} }; }
            createBufferSource() {
                return {
                    connect() { return { connect() {} }; }, disconnect() {},
                    start() { played.push(this.buffer); }, stop() { stopped.push(this.buffer); }
                };
            }
        }
    };
    const storage = new Map();
    vm.runInNewContext(clock, {
        window, document, navigator: {}, Event, AbortSignal, AbortController, setInterval() {},
        performance: { now: () => 10 },
        localStorage: { getItem: key => storage.get(key), setItem: (k, v) => storage.set(k, v), removeItem: k => storage.delete(k) },
        fetch: async url => ({ ok: true, json: async () => ({ since: 1000, serverNow: 81000 }), arrayBuffer: async () => url })
    });
    const apply = values => window.dttIdle.configure({ alarmVolume: 80, speechVolume: 70, speechAvailable: true, ...values });
    return { apply, mute, played, stopped, unlock: element("[data-open-sounds]").click, update: window.dttIdle.update };
}

test("saved melody and speech switches are independent and stop the playing source", async () => {
    const { apply, played, stopped, unlock, update } = fixture();
    await tick();
    await unlock();
    apply({ alarm: true });
    await tick();
    assert.deepEqual(played, ["/melody"]);
    apply({ speech: true });
    await tick();
    assert.deepEqual(stopped, ["/melody"]);
    update();
    await tick();
    assert.deepEqual(played, ["/melody", "/tts"]);
    apply({ speech: false });
    await tick();
    assert.deepEqual(stopped, ["/melody", "/tts"]);
    apply({ alarm: true, alarmVolume: 0, speech: true, speechAvailable: false });
    await tick();
    assert.equal(played.length, 2);
});

test("mute stops speech and resume restarts it without resetting the clock", async () => {
    const { apply, mute, played, stopped, unlock } = fixture();
    await tick();
    apply({ speech: true });
    await unlock();
    await tick();
    mute.click();
    await tick();
    assert.equal(mute.textContent, "Resume");
    assert.deepEqual(stopped, ["/tts"]);
    mute.click();
    await tick();
    assert.deepEqual(played, ["/tts", "/tts"]);
    assert.equal(mute.textContent, "Mute");
    mute.click();
});
