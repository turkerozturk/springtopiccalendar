const { test } = require("node:test");
const assert = require("node:assert/strict");
const { matches, changes, payload } = require("../../main/resources/static/js/entry-context.js");
const { read, mark, point, apply, pasted } = require("../../main/resources/static/js/place-fields.js");

test("filter separates roles and folds Turkish text without losing equal names", () => {
    const rows = [
        { id: 2, name: "Çağrı", category: "İş", kind: "contact" },
        { id: 3, name: "Çağrı", category: "Okul", kind: "contact" },
        { id: 4, name: "Çağrı", category: "İş", kind: "place" }
    ];
    assert.deepEqual(matches(rows, "contact", "CAGRI"), rows.slice(0, 2));
    assert.deepEqual(matches(rows, "contact", "is çağ"), [rows[0]]);
    assert.deepEqual(matches(rows, "place", ""), [rows[2]]);
});

test("post only the context delta, with labels but no coordinates in the draft", () => {
    const existing = new Map([[2, { id: 2, kind: "place" }], [3, { id: 3, kind: "contact" }]]);
    const selected = new Map(existing);
    assert.equal(payload(changes(existing, selected)), null);
    selected.delete(2);
    selected.set(4, { id: 4, name: "B", category: "Home", kind: "place", mapsUrl: "sensitive" });
    selected.set(5, { id: 5, name: "A", category: "Friends", kind: "contact" });
    const delta = changes(existing, selected);
    assert(!JSON.stringify(delta).includes("sensitive"));
    assert.deepEqual(payload(delta), { addPlaces: [4], addContacts: [5], removeContext: [2] });
    assert.deepEqual(payload(changes(existing, new Map())).removeContext, [2, 3]);
});

test("marker, CRLF, unknown fields and Markdown after a blank line survive a place edit", () => {
    for (const text of ["#food", "#places", "#place Home", "notes\n#place"]) assert.equal(read(text), null);
    const original = "#PLACE  \r\n  Latitude = 40,11  \r\nlongitude -73.55\r\nother: X\r\n\r\nlatitude: 2\r\n";
    assert.equal(apply(original, "40,11", "-73.55"), original);
    assert.equal(apply(original, "-35,1", "20"), original.replace("40,11", "-35.1").replace("-73.55", "20"));
    assert.equal(apply(original, "", ""), "#PLACE  \r\nother: X\r\n\r\nlatitude: 2\r\n");
    assert.equal(apply(mark("hello", "place"), "1", "2"), "#place\nlatitude: 1\nlongitude: 2\n\nhello");
    assert.equal(mark("free text", "contact"), "#contact\n\nfree text");
    assert.equal(apply("#place", "", ""), "#place");
    assert.throws(() => apply("#place\nlatitude: 1\nlatitude: 2", "2", "8"), /duplicate/);
});

test("pasted pairs, signed decimal commas and bounds, no partial or malformed coordinates", () => {
    assert.deepEqual(pasted("41.1234, 29.125"), ["41.1234", "29.125"]);
    assert.deepEqual(pasted("-12,123; -50,52"), ["-12.123", "-50.52"]);
    assert.equal(pasted("41,0082"), null);
    assert.deepEqual(point("0", "-180"), ["0", "-180"]);
    assert.deepEqual(point("-90", "+180"), ["-90", "+180"]);
    for (const [lat, lng] of [["91", "0"], ["-90.0000000000001","12"], ["1","180.1"], ["0",""],
        ["NaN", "0"], ["1e2","1"], ["1","javascript:alert(1)"]]) {
        assert.equal(point(lat, lng), null);
        assert.throws(() => apply("#place", lat, lng), /invalid/);
    }
});

const { locate } = require("../../main/resources/static/js/place-fields.js");
test("OSM marker and Google pin win over the viewport, including zero and negative values", () => {
    assert.deepEqual(locate("https://www.openstreetmap.org/?mlon=-73.9&mlat=0#map=15/12/34"),
        { pair: ["0","-73.9"], center: false });
    assert.deepEqual(locate("https://openstreetmap.org/#map=17/41.234/29.56&layers=N"),
        { pair: ["41.234","29.56"], center: true });
    assert.deepEqual(locate("https://www.google.com/maps/place/Park/@12,23,17z/data=!8m2!3d41.23!4d-29.45!16sabc").pair,
        ["41.23","-29.45"]);
    assert.deepEqual(locate("https://maps.google.com/maps/@1,-2,15z"), { pair: ["1","-2"], center: true });
});

test("coordinate formats, provider-specific axis order, incomplete or invalid links", () => {
    for (const input of ["https://www.google.com/maps/search/?api=1&query=41.1%2C29.2",
        "https://maps.apple.com/?ll=41.1,29.2", "https://yandex.com.tr/harita/?ll=29.2%2C41.1&z=14",
        "https://bing.com/maps?cp=41.1~29.2", "https://waze.com/ul?ll=41.1,29.2",
        "geo:41.1,29.2", "41,1; 29,2", "latitude: 41.1\nlongitude: 29.2",
        "https://maps.example/?lng=29.2&lat=41.1"]) assert.deepEqual(locate(input)?.pair, ["41.1","29.2"], input);
    for (const input of ["https://maps.app.goo.gl/xyz123", "https://osm.org/go/abc",
        "https://osm.org/?mlat=100&mlon=29#map=10/40/28","https://osm.org/#map=12/44/181",
        "javascript:foo?ll=12,34", "https://example.org/?lat=41","https://example.org/%zz","not a link"])
        assert.equal(locate(input), null);
});

test("radius can be set and cleared without changing prose or existing coordinates", () => {
    const s = "#place\nlatitude: 41\nlongitude: 29\n\nradius: 3";
    const saved = apply(s, "41", "29", "50");
    assert.equal(read(saved).values.radius, "50");
    assert.equal(apply(saved, "41", "29", ""), s);
    assert.throws(() => apply(s, "41", "29", "50001"));
});
