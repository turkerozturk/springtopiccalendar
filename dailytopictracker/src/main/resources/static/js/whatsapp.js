(() => {
    "use strict";
    const el = id => document.getElementById("wa-" + id);
    const root = document.getElementById("wa"), source = el("source"), map = el("map");
    const words = Object.fromEntries([...el("labels").children].map(n => [n.dataset.key,n.textContent]));
    const node = (tag,text) => Object.assign(document.createElement(tag),{textContent:text});
    const fold = s => s.toLowerCase().normalize("NFD").replace(/\p{M}/gu,"").replaceAll("ı","i");
    let token, mappings = [], reviewed = false;

    function status(text, error=false) {
        const area = el("status");
        area.hidden = !text;
        area.className = "alert " + (error ? "alert-danger" : "alert-light");
        area.textContent = text;
        if (error) area.scrollIntoView({block:"nearest"});
    }
    async function send(path, data, success) {
        const form = data instanceof FormData;
        el("fields").disabled = true;
        status(words.busy);
        try {
            const response = await window.dttSession.write(root.dataset.url+"/"+path,{
                method:"POST", headers:form ? {} : {"Content-Type":"application/json"},
                body:form ? data : JSON.stringify(data)
            });
            const json = await response.json();
            if (!response.ok) { status(words[json.error] || words.error,true); return; }
            status("");
            success(json);
        } catch (error) {
            status(words.error,true);
            if (error instanceof window.dttSession.SessionExpired) window.dttSession.notice(error,root);
        } finally { el("fields").disabled=false; }
    }

    function invalidate() {
        reviewed=false;
        el("review").hidden=true;
        status("");
    }
    function clear() {
        invalidate();
        map.hidden=true;
        mappings=[];
        el("chats").replaceChildren();
    }
    for (const info of source.querySelectorAll("[data-time]"))
        info.textContent = new Date(Number(info.dataset.time)).toLocaleString()+" · "+Number(info.dataset.size).toLocaleString()+" B";
    const initial = new URLSearchParams(location.search).get("source");
    for (const check of source.querySelectorAll("[name=transfer]")) {
        if (initial===check.value) {
            check.checked=true;
            check.closest("label").scrollIntoView({block:"nearest"});
        }
    }
    source.onchange=clear;
    map.oninput=invalidate;
    map.onchange=invalidate;

    function mapping(chat,index,topics) {
        const box = el("card").content.firstElementChild.cloneNode(true);
        const check = box.querySelector("[type=checkbox]"), select = box.querySelector("select");
        const filter = box.querySelector("[type=search]"), name = box.querySelector("[type=text]");
        const history = box.querySelector(".wa-last");
        box.querySelector("strong").textContent=chat.file;
        box.querySelector(".wa-meta").textContent=chat.count+" "+words.messages+" · "+chat.skipped+" "+words.skipped;
        box.querySelector(".wa-sample").textContent=chat.first+(chat.count>1 ? "\n"+chat.last : "");
        name.value=chat.name;
        const exact = topics.filter(t=>chat.name && t.name.trim().toLowerCase()===chat.name.toLowerCase());
        function update() {
            const creating = select.value==="new";
            name.closest("label").hidden=!creating;
            name.required=creating && check.checked;
            history.replaceChildren();
            const topic = topics.find(t=>String(t.id)===select.value);
            if (topic) {
                history.append(words.last+" · "+(topic.last || "—")+"    /    "+words.lastChat+" · "+(topic.lastChat || "—"));
                if (topic.lastChat) {
                    const since=node("button",words.since);
                    since.className="btn btn-link btn-sm";
                    since.type="button";
                    since.onclick=()=>{ el("from").value=topic.lastChat; invalidate(); };
                    history.append(since);
                }
            }
        }
        function options(value) {
            const q=fold(filter.value.trim());
            select.replaceChildren(new Option(words.pick,""),new Option(words.new,"new"));
            let n=0;
            for (const t of topics) {
                if (String(t.id)!==value && (!t.key.includes(q) || n>=60)) continue;
                select.add(new Option(t.label,String(t.id)));
                n++;
            }
            select.value=value;
            update();
        }
        filter.oninput=()=>options("");
        select.onchange=update;
        check.onchange=()=>{
            for (const field of [filter,select,name]) field.disabled=!check.checked;
            box.classList.toggle("wa-off",!check.checked);
            update();
        };
        options(exact.length===1 ? String(exact[0].id) : exact.length ? "" : "new");
        el("chats").append(box);
        return () => !check.checked ? null : {index,topic:select.value==="new" ? null : Number(select.value),
            name:name.value.trim()};
    }

    source.onsubmit=e=>{
        e.preventDefault();
        const data=new FormData(source), files=[...el("file").files];
        if (!files.length && !data.has("transfer")) return status(words.empty,true);
        if (files.reduce((n,f)=>n+f.size,0)>9*1024*1024) return status(words.limit,true);
        if (data.has("transfer")) data.set("transfer",data.getAll("transfer").join(","));
        for (const file of files) data.append("files",file);
        clear();
        send("read",data,result=>{
            token=result.token;
            const topics=result.topics.map(t=>{
                const label=t.name+" · "+(t.category||"")+" · #"+t.id;
                return {...t,label,key:fold(label)};
            });
            mappings=result.chats.map((chat,i)=>mapping(chat,i,topics));
            el("ignored").hidden=!result.ignored.length;
            el("ignored").textContent=words.ignored+": "+result.ignored.join(", ");
            map.hidden=false;
            map.scrollIntoView({block:"start"});
        });
    };
    el("clear").onclick=()=>{ el("from").value=el("to").value=""; invalidate(); };
    el("cancel").onclick=()=>send("cancel",{token},()=>{ source.reset(); clear(); });
    map.onsubmit=e=>{
        e.preventDefault();
        invalidate();
        const targets=mappings.map(get=>get()).filter(Boolean);
        if (!targets.length || targets.some(t=>t.topic===0 || t.topic===null && !t.name)) return status(words.mapping,true);
        const options={targets,from:el("from").value||null,to:el("to").value||null};
        send("preview",{token,options},data=>{
            token=data.token;
            reviewed=true;
            render(data.report,false);
        });
    };
    function render(report,done) {
        el("heading").textContent=done ? words.done : words.review;
        const target=el("report");
        target.replaceChildren();
        let total=0;
        for (const r of report.rows) {
            const article=node("article","");
            article.append(node("strong",r.name+" · "+(r.topic ? "#"+r.topic : words.new)));
            if (r.first) article.append(node("small","   "+r.first+" → "+r.last));
            const counts=node("div","");
            counts.className="wa-counts";
            for (const key of ["added","duplicates","created","appended"]) {
                const value=node("div",words[key]);
                value.prepend(node("strong",r[key]));
                counts.append(value);
            }
            article.append(counts);
            if (r.full.length) {
                const alert=node("p",words.full+" · "+r.full.join(", "));
                alert.className="alert alert-warning";
                article.append(alert);
            }
            if (done && r.topic) {
                const link=node("a",words.open);
                link.href=root.dataset.trips+"?topic="+r.topic;
                article.append(link);
            }
            target.append(article);
            total+=r.added;
        }
        if (!total) target.append(node("p",words.nothing));
        el("apply").hidden=el("confirm").hidden=done || !total;
        el("review").hidden=false;
        el("review").scrollIntoView({block:"nearest"});
    }
    el("apply").onclick=()=>{
        if (!reviewed) return;
        send("apply",{token},report=>{
            clear();
            source.reset();
            el("from").value=el("to").value="";
            render(report,true);
        });
    };
})();
