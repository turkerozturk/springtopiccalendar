const { test } = require("node:test");
const assert = require("node:assert/strict");
const { apply, bind } = require("../../main/resources/static/js/select-filter.js");

function option(value, textContent) {
    return { value, textContent };
}

test("category filtering matches Turkish letters and groups in any order and clears hidden selections", () => {
    const select = { value: "1", options: [
        option("", "Select a category"), option("1", "İş / Çalışma"), option("2", "Ev / Mutfak")
    ] };
    assert.equal(apply(select, "  calis   IS "), 1);
    assert.equal(select.value, "1");
    assert.ok(select.options[2].hidden && select.options[2].disabled);
    assert.equal(apply(select, "mutfak"), 1);
    assert.equal(select.value, "");
    assert.equal(apply(select, ""), 2);
    assert.equal(select.value, "");
    assert.ok(select.options.every(o => !o.disabled && !o.hidden));
});

test("idle add stays on this page even when lists load late or a chosen destination disappears", () => {
    const select = { value: "stay", options: [option("stay", "Stay"), option("upcoming", "Upcoming")] };
    assert.equal(apply(select, "ogrenme", "stay"), 0);
    select.options.push(option("list:1", "List · Öğrenme"));
    assert.equal(apply(select, "ogrenme", "stay"), 1);
    assert.equal(select.value, "stay");
    select.value = "list:1";
    apply(select, "liste", "stay");
    assert.equal(select.value, "stay");
    apply(select, "", "upcoming", "stay");
    assert.equal(select.value, "upcoming");
    assert.ok(select.options[0].hidden && select.options[0].disabled);
});

test("Enter in a filter focuses the choices without submitting the form", () => {
    const events = {};
    let focused = false, prevented = false;
    bind({ addEventListener(type, handle) { events[type] = handle; } }, { focus() { focused = true; } }, () => {});
    events.keydown({ key: "Enter", preventDefault() { prevented = true; } });
    assert.ok(prevented && focused);
});
