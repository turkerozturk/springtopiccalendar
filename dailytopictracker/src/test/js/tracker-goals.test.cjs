const { test } = require("node:test");
const assert = require("node:assert/strict");
const { byTopic } = require("../../main/resources/static/js/tracker-goals.js");

test("shared marks cover all matching rows, with over-limit warnings first", () => {
    const marks = [
        { id: 1, state: "MET", topics: [1, 2, 3], title: "Clean" },
        { id: 2, state: "AT_LIMIT", topics: [1, 2], title: "Home" },
        { id: 3, state: "OVER", topics: [1], title: "Kitchen" }
    ];
    for (const sequence of [marks, [...marks].reverse()]) {
        const rows = byTopic(sequence);
        assert.equal(rows.get("1").top.id, 3);
        assert.equal(rows.get("2").top.id, 2);
        assert.equal(rows.get("3").top.id, 1);
        assert.deepEqual(rows.get("1").titles.sort(), ["Clean", "Home", "Kitchen"]);
        assert.equal(rows.has("4"), false);
    }
    assert.equal(byTopic([]).size, 0);
});

test("an open goal prevents a shared success being mistaken for completion of every target", () => {
    const rows = byTopic([
        { id: 1, state: "OPEN", topics: [1, 2, 4], title: "Charge 9/10" },
        { id: 2, state: "MET", topics: [1, 3, 4], title: "Home" },
        { id: 3, state: "AT_LIMIT", topics: [4], title: "Stop" }
    ]);
    assert.equal(rows.get("1").state, "PARTIAL");
    assert.equal(rows.has("2"), false);
    assert.equal(rows.get("3").state, "MET");
    assert.equal(rows.get("4").state, "AT_LIMIT");
});
