const { test } = require("node:test");
const assert = require("node:assert/strict");
const { preview } = require("../../main/resources/static/js/entry-split.js");

const basis = {
    durationSeconds: 90,
    intervals: [{ start: 0, end: 60000 }, { start: 90000, end: 120321 }]
};

test("preview reserves a prefix and skips breaks without counting untimed rows", () => {
    const result = preview(basis, -1, 10, [55, 0, 10]);
    assert.equal(result.left, 25);
    assert.equal(result.free, 15);
    assert.deepEqual(result.shares, [[{ start: 10000, end: 60000 }, { start: 90000, end: 95000 }],
        [], [{ start: 95000, end: 105000 }]]);
});

test("a selected range stays separate and carries its last fraction", () => {
    assert.equal(preview(basis, 1, 0, [31]).valid, false);
    assert.equal(preview(basis, 1, 5, [26]).valid, false);
    const result = preview(basis, 1, 5, [25]);
    assert.deepEqual(result.shares, [[{ start: 95000, end: 120321 }]]);
    assert.equal(result.left, 65);
    assert.equal(result.free, 0);
});

test("manual totals, mixed time, and untimed entries do not imply a clock time", () => {
    assert.deepEqual(preview({ durationSeconds: 100, intervals: [] }, -1, 0, [50, 12]).shares, [[], []]);
    assert.deepEqual(preview({ ...basis, durationSeconds: 120 }, -2, 0, [30]).shares, [[]]);
    assert.equal(preview({ ...basis, durationSeconds: 120 }, -2, 0, [31]).valid, false);
    assert.equal(preview({ durationSeconds: null, intervals: [] }, -1, 0, [0]).valid, true);
    assert.equal(preview(basis, -1, 0, [45, 46]).valid, false);
    assert.equal(preview(basis, -1, 0, [-1]).valid, false);
    assert.equal(preview(basis, -1, 0, [NaN]).valid, false);
});
