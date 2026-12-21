const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const { readFileSync } = require("node:fs");
const { webcrypto } = require("node:crypto");
const source = readFileSync(require.resolve("../../main/resources/static/js/entry-drafts.js"), "utf8");

function tab() {
    const data = new Map();
    const storage = {
        getItem: key => data.get(key) ?? null,
        setItem: (key, value) => data.set(key, value),
        removeItem: key => data.delete(key)
    };
    return (savedEntry, scope = "test") => {
        const window = { addEventListener() {}, confirm: () => true };
        const document = { currentScript: { dataset: { savedEntry } }, getElementById: () => ({ dataset: { scope } }) };
        vm.runInNewContext(source, { window, document, sessionStorage: storage, crypto: webcrypto });
        const drafts = window.dttEntryDrafts;
        return async (id, values) => {
            const buttons = {};
            const notice = { querySelector: selector => buttons[selector] ??= {}, classList: { toggle() {} } };
            const draft = drafts.bind(drafts.keyFor(id), notice, () => ({ ...values }), patch => Object.assign(values, patch));
            await draft.start();
            return { draft, values, buttons };
        };
    };
}

test("an entry draft retains only edited fields and does not leak across entries or databases", async () => {
    const page = tab();
    const edit = await page()(4, { note: "a", status: 0, duration: 1 });
    edit.values.note = "b";
    edit.draft.capture();
    assert.deepEqual((await page()(4, { note: "a", status: 0, duration: 9 })).values,
        { note: "b", status: 0, duration: 9 });
    assert.equal((await page()(5, { note: "a" })).values.note, "a");
    assert.equal((await page(null, "second")(4, { note: "a" })).values.note, "a");
});
test("server changes require a choice, and saving a tracker note keeps other pending edits", async () => {
    const page = tab();
    const form = await page()(4, { note: "old", duration: 6 });
    form.values.note = "new";
    form.values.duration = 12;
    form.draft.capture();
    const cell = await page()(4, { note: "other" });
    assert.equal(cell.draft.blocked, true);
    assert.equal(cell.values.note, "other");
    cell.buttons["[data-restore-draft]"].onclick();
    await Promise.resolve();
    assert.equal(cell.values.note, "new");
    cell.draft.finish();
    assert.deepEqual((await page()(4, { note: "saved", duration: 6 })).values, { note: "saved", duration: 12 });
});
test("a failed save or an acknowledgement for an older submission cannot erase a draft", async () => {
    const page = tab();
    let form = await page()(1, { note: "" });
    form.values.note = "a";
    const first = form.draft.submit();
    form = await page()(1, { note: "" });
    assert.equal(form.values.note, "a");
    form.values.note = "b";
    form.draft.capture();
    form = await page(first)(1, { note: "" });
    assert.equal(form.values.note, "b");
    const last = form.draft.submit();
    assert.equal((await page(last)(1, { note: "" })).values.note, "");
});
