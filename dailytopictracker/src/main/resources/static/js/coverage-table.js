(() => {
    "use strict";
    const kinds = ["topic","category","tag"];
    const fold = text => text.toLowerCase().normalize("NFD").replace(/\p{M}/gu,"").replaceAll("ı","i");
    const matches = (name,query) => query.trim().split(/\s+/).every(word => fold(name).includes(fold(word)));

    function includes(row, selected, zero) {
        if (row.point && !zero) return false;
        return kinds.every(k => !selected[k].size || (row.id != null && (k === "tag"
            ? row.tags.some(t => selected.tag.has(t)) : selected[k].has(row[k]))));
    }

    // Report rows are already ordered by start. Only timed rows contribute to the union.
    function summarize(rows) {
        const ids = new Set(), spans = [];
        let total = 0;
        for (const r of rows) {
            if (r.id == null) continue;
            ids.add(r.id);
            if (r.point) continue;
            total += Math.floor((r.end-r.start)/1000);
            const last = spans[spans.length-1];
            if (last && r.start <= last.end) last.end = Math.max(last.end,r.end);
            else spans.push({start:r.start,end:r.end});
        }
        const covered = Math.floor(spans.reduce((sum,s) => sum+s.end-s.start,0)/1000);
        return {count:ids.size,total,covered,spans};
    }

    function tsv(matrix) {
        const cell = value => {
            const s = String(value).replace(/[\t\r\n\u2028\u2029]+/g," ").trim();
            // Do not turn a user-supplied topic/tag into a spreadsheet formula.
            return /^[=+@-]/.test(s) ? "'" + s : s;
        };
        return matrix.map(row => row.map(cell).join("\t")).join("\r\n");
    }

    if (typeof document === "undefined") { module.exports = {includes,summarize,matches,tsv}; return; }
    const el = id => document.getElementById("cv-"+id);
    const root = document.getElementById("coverage-view"), labels = root.dataset;
    const selected = {topic:new Set(),category:new Set(),tag:new Set()};
    const menus = new Map();
    const sort = new Intl.Collator(document.documentElement.lang,{numeric:true,sensitivity:"base"});
    const from = Number(labels.from), length = Number(labels.until)-from;
    const position = ms => (ms-from)*100/length+"%";
    const make = (tag,text,cls="") => {
        const node = document.createElement(tag);
        node.className = cls;
        node.textContent = text;
        if (tag==="button") node.type="button";
        return node;
    };
    const rows = [...document.querySelectorAll("#timeline-rows tr")].map(tr => ({
        tr,id:tr.dataset.coverageId,topic:tr.dataset.topic,category:tr.dataset.category,
        title:tr.querySelector("a")?.textContent ?? labels.noRecord,
        categoryName:tr.querySelector("[data-cv-category] span")?.textContent ?? "",
        point:tr.hasAttribute("data-point"),start:Number(tr.dataset.timeStart),end:Number(tr.dataset.timeEnd),
        when:tr.querySelector("[data-start-label]").textContent,tags:[]
    }));

    function setChoice(kind,key,on) {
        if (on) selected[kind].add(key);
        else selected[kind].delete(key);
        render();
    }

    function readTags(row) {
        row.tags = [];
        for (const li of row.tr.querySelectorAll("[data-topic-tag-list] li")) {
            const tag = li.textContent;
            row.tags.push(tag);
            const button = make("button",tag,"btn btn-outline-secondary");
            button.onclick = () => setChoice("tag",tag,!selected.tag.has(tag));
            li.className = "";
            li.replaceChildren(button);
        }
    }
    rows.forEach(readTags);

    for (const dropdown of root.querySelectorAll("[data-filter]")) {
        const kind = dropdown.dataset.filter;
        const search = dropdown.querySelector("input");
        const list = dropdown.querySelector(".cv-options");
        const menu = {dropdown, list, choices:new Map(), empty:make("span",labels.none,"text-body-secondary")};
        menus.set(kind,menu);
        menu.filter = () => {
            let hits = 0;
            for (const item of list.querySelectorAll("label")) {
                item.hidden = !matches(item.textContent,search.value);
                if (!item.hidden) hits++;
            }
            menu.empty.hidden = hits>0;
        };
        search.oninput = menu.filter;
        dropdown.addEventListener("shown.bs.dropdown",() => {
            search.value="";
            menu.filter();
            search.focus();
        });
    }

    function refreshChoices() {
        for (const [k,menu] of menus) {
            const catalog = new Map();
            for (const row of rows) {
                if (!row.id) continue;
                if (k==="tag") row.tags.forEach(tag => catalog.set(tag,tag));
                else if (k==="category") catalog.set(row.category,categoryPaths.get(row.category) ?? row.categoryName);
                else catalog.set(row.topic,row.title+" · #"+row.topic);
            }
            // Keep a selected label removable even if the last matching topic was edited.
            for (const key of selected[k]) if (!catalog.has(key)) catalog.set(key,menu.choices.get(key).name);
            menu.list.replaceChildren();
            menu.choices.clear();
            for (const [key,name] of [...catalog].sort((a,b) => sort.compare(a[1],b[1]))) {
                const label = make("label","");
                const input = document.createElement("input");
                input.type = "checkbox";
                input.className = "form-check-input";
                input.onchange = () => setChoice(k,key,input.checked);
                menu.choices.set(key,{name,input});
                label.append(input,name);
                menu.list.append(label);
            }
            menu.list.append(menu.empty);
            menu.filter();
        }
        render();
    }

    function highlight(visible,spans) {
        el("highlight").replaceChildren();
        el("points").replaceChildren();
        if (length<=0) return;
        for (const s of spans) {
            const mark = make("span","");
            mark.style.left = position(s.start);
            mark.style.width = (s.end-s.start)*100/length+"%";
            el("highlight").append(mark);
        }
        for (const r of visible) {
            if (!r.point || !Number.isFinite(r.start)) continue;
            const marker = make("button","");
            marker.title = r.when+" · "+r.title;
            marker.setAttribute("aria-label",marker.title);
            marker.style.left = position(r.start);
            marker.onclick = () => {
                r.tr.scrollIntoView({block:"center"});
                r.tr.querySelector("a").focus({preventScroll:true});
            };
            el("points").append(marker);
        }
    }

    function render() {
        const filtered = kinds.some(k => selected[k].size);
        el("reset").hidden = !filtered;
        root.classList.toggle("cv-filtered",filtered);
        el("table").classList.toggle("cv-hide-tags",!el("tags").checked);
        el("feedback").textContent = "";
        el("manual").hidden = true;
        el("selection").replaceChildren();
        for (const [k,menu] of menus) {
            const n = selected[k].size;
            menu.dropdown.querySelector("b").textContent = n || "";
            menu.dropdown.querySelector("button").classList.toggle("active",n>0);
            for (const [key,choice] of menu.choices) {
                choice.input.checked = selected[k].has(key);
                if (!choice.input.checked) continue;
                const chip = make("button",menu.dropdown.querySelector("span").textContent+" · "+choice.name+" ×",
                    "btn btn-sm btn-outline-primary");
                chip.onclick = () => setChoice(k,key,false);
                el("selection").append(chip);
            }
        }
        const visible = [];
        for (const r of rows) {
            r.tr.hidden = !includes(r,selected,el("zero").checked);
            if (r.tr.hidden) continue;
            visible.push(r);
            for (const tag of r.tr.querySelectorAll(".cv-tags button")) {
                const active = selected.tag.has(tag.textContent);
                tag.classList.toggle("active",active);
                tag.setAttribute("aria-pressed",String(active));
            }
        }
        el("table").querySelector(".cv-first-outside")?.classList.remove("cv-first-outside");
        visible.find(r => r.point && !Number.isFinite(r.start))?.tr.classList.add("cv-first-outside");
        const stats = summarize(visible);
        el("count").textContent = stats.count;
        el("total").textContent = window.dttDuration(stats.total);
        el("unique").textContent = window.dttDuration(stats.covered);
        el("empty").hidden = visible.length>0;
        el("copy").disabled = visible.length===0;
        highlight(visible,filtered ? stats.spans : []);
    }

    for (const id of ["zero","tags"]) {
        const key = "dtt.coverage."+id;
        const field = el(id);
        try { field.checked = localStorage.getItem(key)!=="off"; } catch { /* Use page defaults. */ }
        field.onchange = () => {
            try { localStorage.setItem(key,field.checked ? "on" : "off"); } catch { /* Page only. */ }
            render();
        };
    }
    el("reset").onclick = () => {
        kinds.forEach(k => selected[k].clear());
        render();
    };

    document.addEventListener("dtt-topic-tags-saved",e => {
        rows.filter(r => r.topic===String(e.detail.topicId)).forEach(readTags);
        refreshChoices();
    });

    const dialog = el("category");
    const search = dialog.querySelector("input");
    const options = [...dialog.querySelectorAll("[data-id]")];
    const categoryPaths = new Map(options.map(b => [b.dataset.id,b.textContent]));
    const error = dialog.querySelector("[role=alert]");
    let editing;
    dialog.querySelector(".btn-close").onclick = () => dialog.close();
    dialog.oncancel = e => { if (dialog.inert) e.preventDefault(); };
    search.oninput = () => {
        for (const button of options) button.hidden = !matches(button.textContent,search.value);
        dialog.querySelector("[data-empty]").hidden = options.some(b=>!b.hidden);
    };
    search.onkeydown = e => {
        if (e.key!=="Enter" || e.isComposing) return;
        const hits = options.filter(b=>!b.hidden);
        if (hits.length===1) hits[0].click();
    };
    for (const r of rows) {
        const edit = r.tr.querySelector("[data-cv-category]");
        if (!edit) continue;
        edit.onclick = () => {
            editing = r;
            dialog.querySelector("strong").textContent = r.title+" · "+r.categoryName;
            error.textContent = search.value = "";
            search.oninput();
            for (const b of options) b.classList.toggle("active",b.dataset.id===r.category);
            dialog.showModal();
            dialog.querySelector(".list-group").scrollTop = 0;
            search.focus();
        };
    }
    for (const option of options) option.onclick = async () => {
        if (dialog.inert) return;
        const {id,topic,category} = editing;
        if (option.dataset.id===category) { dialog.close(); return; }
        dialog.inert = true;
        try {
            const response = await window.dttSession.write(dialog.dataset.url,{
                method:"POST", headers:{"Content-Type":"application/json"},
                body:JSON.stringify({entry:id,topic,original:category??null,category:option.dataset.id})
            });
            if (response.status!==204) {
                error.textContent = response.status===409 ? dialog.dataset.conflict : dialog.dataset.failed;
                return;
            }
            for (const row of rows) if (row.topic===topic) {
                row.category = row.tr.dataset.category = option.dataset.id;
                row.categoryName = row.tr.querySelector("[data-cv-category] span").textContent = option.dataset.name;
            }
            dialog.close();
            refreshChoices();
        } catch (e) { window.dttSession.notice(e,dialog); }
        finally { dialog.inert = false; }
    };

    el("copy").onclick = async () => {
        const headers = [...el("table").querySelectorAll("th")].map(th => th.textContent);
        headers.splice(4,0,labels.categoryLabel);
        const data = [[labels.dayLabel,...headers]];
        for (const r of rows) if (!r.tr.hidden) {
            data.push([labels.date,r.when,r.tr.cells[1].textContent,r.tr.cells[2].textContent,
                r.title,r.categoryName,r.tags.join(", ")]);
        }
        if (!el("tags").checked) data.forEach(line => line.pop());
        const text = tsv(data);
        const manual = el("manual");
        try {
            await navigator.clipboard.writeText(text);
        } catch {
            // LAN HTTP often lacks the asynchronous clipboard API.
            manual.value = text;
            manual.hidden = false;
            manual.select();
            let copied = false;
            try { copied = document.execCommand("copy"); } catch { /* Leave selected. */ }
            if (!copied) { el("feedback").textContent = labels.fallback; return; }
        }
        manual.hidden = true;
        el("feedback").textContent = labels.copied;
    };
    refreshChoices();
})();
