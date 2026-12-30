const {test} = require("node:test");
const assert = require("node:assert/strict");
const {adjacent,preview} = require("../../main/resources/static/js/timeline.js");
const bath={id:1,start:123,end:720123,basis:{seconds:720}};
const teeth={id:2,start:720123,end:780123,basis:{seconds:60}};
const gap={id:null,start:780123,end:820321};
test("adjust one minute in either direction without mutating the displayed snapshot",()=>{
    const [a,b]=preview(bath,teeth,-60,false);
    assert.equal(a.end-a.start,660000);
    assert.equal(b.end-b.start,120000);
    assert.equal(a.end,b.start);
    assert.deepEqual(preview(a,b,60,false),[bath,teeth]);
    assert.equal(bath.end,720123);
    assert.equal(preview(bath,teeth,61,false),null);
});
test("swapping retains both durations and filling the gap carries the final fraction",()=>{
    const [a,b]=preview(bath,teeth,0,true);
    assert.equal(b.start,123);
    assert.equal(b.end,a.start);
    assert.equal(a.end-a.start,720000);
    assert.equal(a.end,teeth.end);
    const [expanded,empty]=preview(teeth,gap,40,false);
    assert.equal(expanded.end,gap.end);
    assert.equal(empty.start,empty.end);
    assert.equal(preview(teeth,gap,-61,false),null);
});
test("overlaps including a longer parallel interval prevent accidental swaps",()=>{
    assert.ok(adjacent([bath,teeth,gap],0,1));
    assert.ok(adjacent([bath,teeth,gap],2,1));
    assert.ok(!adjacent([bath,teeth],0,-1));
    assert.ok(!adjacent([bath,gap],0,1));
    assert.ok(!adjacent([{id:3,start:0,end:1000000},bath,teeth],1,2));
});
