const test = require("node:test");
const assert = require("node:assert/strict");
const { indexTopics, matches } = require("../../main/resources/static/js/topic-links.js");

const index = indexTopics(["Mutfak", "mutfak temizliği", "Temizliği", "Işık", "İş", "ev işi",
    "Ev İşi", "C++", "Şarj"].map((name, i) => ({ name, id: i + 1 })));
function read(text) {
    return matches(text, index).map(m => [text.slice(m.start, m.end), m.targets.map(t => t.id)]);
}

test("longest whole title wins and the original spelling and spacing survive", () => {
    assert.deepEqual(read("Mutfak temizliği, Mutfak  Temizliği. mutfak temizliği Mutfakçı."),
        [["Mutfak temizliği", [2]], ["Mutfak  Temizliği", [2]]]);
});
test("Turkish case, decomposed dotted I and punctuation, without substring matches", () => {
    assert.deepEqual(read("IŞIK Işık ışık İŞ I\u0307ş C++ Şarjı Şarj'ın XRŞarj _Şarj"),
        [["IŞIK", [4]], ["Işık", [4]], ["İŞ", [5]], ["I\u0307ş", [5]], ["C++", [8]], ["Şarj", [9]]]);
});
test("ambiguous titles keep all candidate ids", () => {
    assert.deepEqual(read("Ev işi"), [["Ev işi", [6, 7]]]);
});
test("plain-text Markdown links, code, URLs and email addresses remain untouched", () => {
    assert.deepEqual(read("https://site/Mutfak Mutfak@site.org [Mutfak](/topics/3) `İş` (Şarj)"),
        [["Şarj", [9]]]);
});
