const test = require("node:test");
const assert = require("node:assert/strict");
const { includes, summarize, matches, tsv } = require("../../main/resources/static/js/coverage-table.js");

const row = {id:"1",topic:"12",category:"3",tags:["Ev","Düzenleme"],start:10000,end:30000};

test("multi-select is OR within each field, AND across fields, with a separate point switch", () => {
    const selected = { topic:new Set(),category:new Set(),tag:new Set() };
    assert.ok(includes({},selected,false));
    selected.tag.add("Ev");
    selected.tag.add("Şarj");
    assert.ok(!includes({},selected,true));
    selected.category.add("3");
    selected.topic.add("12");
    assert.ok(includes(row,selected,false));
    assert.ok(!includes({...row,point:true},selected,false));
    assert.ok(includes({...row,point:true},selected,true));
    assert.ok(!includes({...row,category:"4"},selected,true));
    assert.ok(!includes({...row,tags:["Düzenleme"]},selected,true));
    assert.ok(matches("Günlük / İşyerim","is gun"));
});

test("unique entry count, sum of intervals and time with overlaps removed are distinct", () => {
    assert.deepEqual(summarize([
        {start:0,end:10000}, row,
        {id:"3",point:true,start:15000},
        {id:"2",start:20000,end:40000},
        {...row,start:50000,end:60000},
        {id:"4",point:true,start:NaN}
    ]),{count:4,total:50,covered:40,spans:[{start:10000,end:40000},{start:50000,end:60000}]});
    assert.deepEqual(summarize([]),{count:0,total:0,covered:0,spans:[]});
});

test("clipboard cells keep Turkish text, flatten line breaks and escape spreadsheet formulas", () => {
    assert.equal(tsv([["Kayıt","Süre"],[" Şarj\nedildi\t","00:00:00"],[" =1+2","@SUM"]]),
        "Kayıt\tSüre\r\nŞarj edildi\t00:00:00\r\n'=1+2\t'@SUM");
});
