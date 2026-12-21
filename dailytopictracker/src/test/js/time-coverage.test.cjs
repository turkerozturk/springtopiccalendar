const test = require("node:test");
const assert = require("node:assert/strict");
const { clock } = require("../../main/resources/static/js/time-coverage.js");

test("report clock uses the server zone and preserves sub-second endpoints", () => {
    const time = clock(10800000, Infinity, 10800000);
    const midnight = Date.parse("2026-12-21T21:00:00.456Z");
    assert.equal(time.display(midnight), "2026-12-22T00:00:00");
    assert.equal(time.parse("2026-12-22T00:00", midnight), midnight);
    assert.equal(time.parse("2026-12-22T00:15", midnight), midnight + 900000 - 456);
});
test("spring gaps are invalid and repeated autumn hours retain their UTC offset", () => {
    const spring = clock(3600000, Date.parse("2026-03-29T01:00Z"), 7200000);
    assert.ok(Number.isNaN(spring.parse("2026-03-29T02:30", 0)));
    const fall = clock(7200000, Date.parse("2026-10-25T01:00Z"), 3600000);
    for (const hour of ["00", "01"]) {
        const original = Date.parse("2026-10-25T" + hour + ":15Z");
        assert.equal(fall.parse("2026-10-25T02:30", original), original + 900000);
    }
});
