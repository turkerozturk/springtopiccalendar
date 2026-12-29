const { test } = require("node:test");
const assert = require("node:assert/strict");
const { labels, series, duration } = require("../../main/resources/static/js/tag-trend.js");

test("daily tag lines include empty days, leap days and DST weekends", () => {
    const dates = labels("2024-02-28", "2024-03-01");
    assert.deepEqual(dates, ["2024-02-28","2024-02-29","2024-03-01"]);
    assert.deepEqual(series("2024-03-01:7,2024-02-28:120",dates), [120,0,7]);
    assert.equal(labels("2024-03-30","2024-04-01").length,3);
    assert.deepEqual(series("",labels("2026-12-29","2026-12-29")),[0]);
    assert.equal(duration(90061),"25:01:01");
});

test("trend keeps pie colors and shares while toggling lines and changing windows", () => {
    const source = require("node:fs").readFileSync(require.resolve("../../main/resources/static/js/tag-trend.js"),"utf8");
    const element = () => ({
        style: {}, children: [], classList: { add() {} },
        append(...nodes) {
            for (const n of nodes) if (typeof n==="object") n.parentElement = this;
            this.children.push(...nodes);
        },
        addEventListener(key,handler) { this[key]=handler; }
    });
    const controls = new Map();
    const get = key => {
        if (!controls.has(key)) controls.set(key,element());
        return controls.get(key);
    };
    const panel = {dataset:{from:"2024-12-31",through:"2026-01-01"},querySelector:get,hidden:true};
    const rows = Array.from({length:7},(_,i)=>({
        dataset:{days:"2024-12-31:4,2026-01-01:3", timeLabel:i ? "tag"+i : "İş"},
        querySelector:()=>({style:{backgroundColor:"color"+i},cloneNode:element})
    }));
    const document = { getElementById:()=>panel, querySelectorAll:()=>rows, createElement:element };
    let graph;
    class Chart {
        constructor(canvas,opts) { graph=this; this.data=opts.data; }
        update() {}
    }
    require("node:vm").runInNewContext(source,{document,window:{Chart},Chart});
    assert.equal(panel.hidden,false);
    assert.equal(graph.data.datasets.length,6);
    assert.equal(graph.data.datasets[0].borderColor,"color0");
    assert.equal(graph.data.labels.length,366);
    get("[data-clear]").onclick();
    assert.equal(graph.data.datasets.length,0);
    get("[data-all]").onclick();
    assert.equal(graph.data.datasets.length,7);
    get("input[type=search]").oninput({target:{value:"is"}});
    assert.equal(get("[data-lines]").children[0].hidden,false);
    assert.equal(get("[data-lines]").children[1].hidden,true);
    get("[data-older]").onclick();
    assert.equal(graph.data.datasets[0].data[0],4);
    assert.equal(get("[data-older]").disabled,true);
    get("[data-newer]").onclick();
    assert.equal(graph.data.datasets[0].data.at(-1),3);
});
