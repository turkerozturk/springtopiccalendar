const test = require("node:test");
const assert = require("node:assert/strict");
const density = require("../../main/resources/static/js/image-export.js");

test("JPEG density is inserted once and updated on both axes", () => {
    const source = Uint8Array.of(255,216,255,219,0,2,255,217);
    const first = density(source,"JPEG",300);
    assert.equal(first.length,source.length+18);
    assert.deepEqual([...first.slice(13,18)],[1,1,44,1,44]);
    const second = density(first,"JPEG",72);
    assert.equal(first.length,second.length);
    assert.deepEqual([...second.slice(13,18)],[1,0,72,0,72]);
    assert.deepEqual(second.slice(20),source.slice(2));
});

test("PNG pHYs is unique before IDAT and uses pixels per metre", () => {
    const bytes = Buffer.from("89504e470d0a1a0a000000004944415435af061e","hex");
    const first = density(bytes,"PNG",96);
    const second = Buffer.from(density(first,"PNG",300));
    assert.equal(second.length,bytes.length+21);
    assert.equal(second.indexOf("pHYs"),12);
    assert.equal(second.indexOf("IDAT"),33);
    assert.equal(second.readUInt32BE(16),11811);
    assert.equal(second.readUInt32BE(20),11811);
    assert.equal(second[24],1);
    assert.equal(second.readUInt32BE(25),0x78a53f76);
});

test("reject invalid DPI before serializing density metadata", () => {
    for (const value of [NaN,0,1.2,65536]) assert.throws(() => density([],"PNG",value),RangeError);
});
