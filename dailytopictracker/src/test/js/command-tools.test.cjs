const {test} = require("node:test");
const assert = require("node:assert/strict");
const {catalog, prepare, edit, terms, step} = require("../../main/resources/static/js/command-tools.js");
const db = catalog(["Lahana", "Domates", "Yoğurt", "Şalgam Suyu", "Fıstık", "Tahin Helvası",
    "Çipotle Sos", "Hamburger Sos", "Kova Tavuk", "Tahin", "Su", "Su"].map((name, i) =>
        ({name, id: i === 5 ? 388 : i+1, food: true})));

test("dictated Turkish foods, longest multi-word match and stable references", () => {
    const raw = "lahana 30 domates 100 yoğurt 100 şalgamSuyu 100 fıstık 25 tahin helvası 100 ÇipotleSos 10 HamburgerSos 20 KovaTavuk 300.";
    const expected = '"Lahana 30" "Domates 100" "Yoğurt 100" "ŞalgamSuyu 100" "Fıstık 25" "*{#388|Tahin Helvası} 100" "ÇipotleSos 10" "HamburgerSos 20" "KovaTavuk 300".';
    const result = prepare(raw, db);
    assert.equal(result.text, expected);
    assert.equal(prepare(expected, db).text, expected);
    assert.equal(result.items.length, 9);
    assert.equal(result.orphan, false);
});

test("dates, measurements, meals, decimal commas, corrections and ambiguity", () => {
    const text = "'today' lahana a20+b50x2 domates -2,5\n\"3 km Yürüyüş\"";
    assert.equal(prepare(text, db).text, "'today' \"Lahana a20+b50x2\" \"Domates -2,5\"\n\"3 km Yürüyüş\"");
    assert.equal(prepare("su 30", db).ambiguous, true);
    assert.equal(prepare("*{#11|Su} 30", db).ambiguous, false);
    assert.equal(prepare("unknown 35", db).orphan, true);
    assert.deepEqual(terms("a20+b50x2")[1], {meal:"b", grams:"50", times:"2"});
    assert.equal(terms("a20+b50x"), null);
    assert.equal(step("0,2", -1), "-0.8");
    assert.equal(step("-0.8", 10), "9.2");
});

test("cursor edits keep dates, lines, punctuation and explicit IDs intact", () => {
    function apply(text, pos, action, end = pos) {
        const r = edit(text, pos, end, action);
        return r ? text.slice(0,r.start) + r.value + text.slice(r.end) : text;
    }
    assert.equal(apply("önce\nŞalgamSuyu.", 8, "split"), "önce\nŞalgam Suyu.");
    assert.equal(apply("ev işleri", 2, "join"), "evİşleri");
    assert.equal(apply("ev\nışık", 1, "join"), "ev\nışık");
    assert.equal(apply("ışık", 3, "toggle"), "Işık");
    assert.equal(apply("İş", 0, "toggle"), "iş");
    assert.equal(apply("*{#388|Tahin Helvası}", 8, "toggle"), "*{#388|Tahin Helvası}");
    assert.equal(apply("Lahana 30.", 2, "quote"), '"Lahana 30".');
    assert.equal(apply('"Lahana 30".', 8, "quote"), "Lahana 30.");
    assert.equal(apply("üç küçük elma", 3, "quote", 13), 'üç "küçük elma"');
});

test("no partial quantities on malformed input", () => {
    for (const raw of ["lahana a20+b50x", "lahana 40+oops", "lahana 50g", "domates 12.5.5"]) {
        assert.equal(prepare(raw, db).orphan, true, raw);
    }
});
