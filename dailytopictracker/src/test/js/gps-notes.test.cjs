const test = require("node:test");
const assert = require("node:assert/strict");
const {append,points} = require("../../main/resources/static/js/gps-notes.js");

test("GPS appends at end and accepts multiple points, year-day-month", () => {
    const now = new Date(2026,11,28,15,45,0);
    let note = append("a20+b50x2\nold note\n", now, 41.03,-0.1);
    assert.equal(note,"a20+b50x2\nold note\ngpscoordinates: 2026-28-12 15:45:00 41.030000 -0.100000");
    note = append(note, now, 0, 180);
    assert.deepEqual(points(note).map(m=>m[1]), ["41.030000","0.000000"]);
});

test("skip invalid coordinates and trailing data", () => {
    for (const pair of ["91 10","5 181","1 3?url","1 Infinity","1 3 <tag>"]) {
        assert.deepEqual(points("gpscoordinates: 2026-28-12 12:00:00 "+pair), []);
    }
});
