const { test } = require("node:test");
const assert = require("node:assert/strict");
const { read, apply } = require("../../main/resources/static/js/food-fields.js");

test("requires a first-line food marker, not a substring", () => {
    for (const text of ["#foodie\n23", "item\n#food", "#food abc", ""]) assert.equal(read(text), null);
    assert.equal(read("#FOOD  \nkcal 18").values.kcal, "18");
    assert.equal(apply("#food", { fat: "3,2" }), "#food\nfat 3,2");
});

test("preserves legacy positions, line endings and all text after the header", () => {
    const original = "#food\r\n100\r\n  2 \r\n3\r\n4\r\n5\r\n6\r\n7\r\n8\r\n\r\n# Recipe\r\nprotein 73\r\n";
    assert.equal(read(original).values.fat_saturated, "7");
    assert.equal(apply(original, { fat: "2,5", protein: "", price: "5" }),
        original.replace("  2 ", "  2,5 ").replace("\n4\r", "\n0\r").replace("\n8\r", "\n8\r\nprice 5\r"));
    assert.equal(apply(original, read(original).values), original);
});

test("changes just the effective label, accepting aliases and retaining extra metadata", () => {
    const text = "#food\nKCAL : 100\nfat-saturated 1,5\nprotein 3\ncustom 20\nprotein=4\n\n# Note\nkcal 55";
    assert.equal(read(text).values.protein, "4");
    assert.equal(apply(text, { fat_saturated: "2", protein: "5.2", kcal: "90" }),
        text.replace("100", "90").replace("1,5", "2").replace("=4", "=5.2"));
    const both = "#food\nfat_saturated 5\nfat-saturated 1";
    assert.equal(apply(both, { fat_saturated: "3" }), both.replace("5", "3"));
});

test("rejects invalid numbers and dates before updating the description", () => {
    for (const value of ["-3", "1+2", "4,5,2", "none"]) assert.throws(() => apply("#food", { fat: value }), /fat/);
    assert.throws(() => apply("#food", { "price-date": "2026-02-29" }), /price-date/);
    assert.equal(apply("#food", { "price-date": "2028-02-29" }), "#food\nprice-date 2028-02-29");
});

test("barcode is optional text and preserves legacy values and notes", () => {
    const source = "#food\r\n89\r\n2\r\n\r\nbarcode: other";
    const updated = apply(source, { barcode: "00123456" });
    assert.equal(updated, "#food\r\n89\r\n2\r\nbarcode 00123456\r\n\r\nbarcode: other");
    assert.equal(read(updated).values.barcode, "00123456");
    assert.equal(read(updated).values.fat, "2");
    assert.equal(apply(updated, { barcode: "" }), source);
    assert.throws(() => apply(source, { barcode: "x\nfat 9" }), /barcode/);
});

const { start, update, note, adjust, convert } = require("../../main/resources/static/js/food-fields.js");

test("start food without treating the existing topic text as nutrients", () => {
    const old = "protein 40\n\n# Recipe";
    const draft = start(old);
    assert.equal(start(draft), draft);
    assert.equal(note(draft), old);
    assert.equal(update(draft, {kcal:"100",notes:old}), "#food\nkcal 100\n\n"+old);
    assert.equal(start(""), "#food");
    for (const type of ["#place", "#CONTACT\nphone 123"]) assert.throws(() => start(type));
});

test("note editing keeps unknown metadata and legacy CRLF values, including leading barcode zeros", () => {
    const before = "#food\r\n100\r\n5\r\nother 77\r\nbarcode 00120\r\n\r\n**milk**\r\n2";
    assert.equal(update(before, {notes: "**milk**\n2"}), before);
    const after = update(before, {notes:"New\nsugar 99",fat:"3,5"});
    assert.equal(after,"#food\r\n100\r\n3,5\r\nother 77\r\nbarcode 00120\r\n\r\nNew\r\nsugar 99");
    assert.equal(read(after).values.sugar,undefined);
    assert.equal(note(update(after,{notes:""})),"");
});

test("one decimal control and reversible energy and salt conversions", () => {
    assert.equal(adjust("0,2","0.1"),"0,3");
    assert.equal(adjust("1","-100"),"0");
    assert.equal(adjust("","+0.01"),"0.01");
    assert.equal(convert("sodium","0,4",false),"1");
    assert.equal(convert("sodium","1",true),"0.4");
    assert.equal(convert("kcal","418,4",true),"100");
    assert.equal(convert("kcal","100",false),"418.4");
    assert.throws(() => convert("sodium","-1",true));
});
