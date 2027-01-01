(() => {
    const size = p => Math.floor((p.end-p.start)/1000);
    const capacity = p => p.id == null ? size(p) : Math.min(size(p),p.basis.seconds);
    const overlap = (a,b) => a.start < b.end && b.start < a.end;
    function adjacent(rows, i, j) {
        const a = rows[Math.min(i,j)], b = rows[Math.max(i,j)];
        return Boolean(a && b && a.end===b.start && a.id!==b.id && size(a)>0 && size(b)>0
            && !rows.some(c => c!==a && c!==b && (overlap(a,c) || overlap(b,c))));
    }
    function preview(a,b,shift,swap) {
        if (swap) {
            const cut = a.start+(b.end-b.start);
            return [{...a,start:cut,end:b.end},{...b,start:a.start,end:cut}];
        }
        if (shift < -capacity(a) || shift > capacity(b)) return null;
        let cut = a.end+shift*1000;
        if (shift<0 && cut-a.start<1000) cut=a.start;
        if (shift>0 && b.end-cut<1000) cut=b.end;
        return [{...a,end:cut},{...b,start:cut}];
    }
    function slice(p, amount, tail) {
        if (!p || !Number.isInteger(amount) || amount<=0 || amount>capacity(p)) return null;
        const length=amount===size(p) ? p.end-p.start : amount*1000;
        const start=tail ? p.end-length : p.start;
        return {start,end:start+length};
    }
    function wholeRun(p) {
        if (!p?.id) return false;
        const matches=p.basis.intervals.filter(([start,end])=>start<p.end && end>p.start);
        return matches.length===1 && matches[0][0]===p.start && matches[0][1]===p.end;
    }
    if (typeof document === "undefined") { module.exports = { adjacent,preview,slice,wholeRun }; return; }
    const dialog = document.getElementById("time-adjust");
    const get = key => dialog.querySelector("[data-"+key+"]");
    const labels = get("normal").dataset;
    const {day,through} = document.getElementById("coverage-editor").dataset;
    const snapshots = JSON.parse(document.getElementById("timeline-data").textContent);
    const clock = new Intl.DateTimeFormat("en-GB",{timeZone:dialog.dataset.zone,hourCycle:"h23",
        hour:"2-digit",minute:"2-digit",second:"2-digit"});
    const elements = [...document.querySelectorAll("#timeline-rows tr:not([data-point])")];
    const rows = elements.map(el => {
        const id = Number(el.dataset.coverageId) || null;
        return {id,start:+el.dataset.timeStart,end:id ? +el.dataset.timeEnd : Math.min(+through,+el.dataset.timeEnd),
            basis:id ? snapshots[id] : null};
    });
    const name = i => elements[i].querySelector("a")?.textContent || get("take").dataset.gapLabel;
    const label = (i,p) => name(i)+" · "+clock.format(p.start)+" – "+clock.format(p.end)+" · "+window.dttDuration(size(p));
    let index, direction, delta, swap, busy=false;
    const choices = [...dialog.querySelectorAll("[data-choice]")];
    const steps = [-300,-60,-10,-1,300,60,10,1].map(n => {
        const b=document.createElement("button");
        b.className="btn btn-outline-primary px-1";
        b.textContent=(n<0?"−":"+")+(Math.abs(n)>=60 ? Math.abs(n)/60+"m" : Math.abs(n)+"s");
        b.onclick=()=>{ delta+=n; render(); };
        get("steps").append(b);
        return {b,n};
    });
    function select(dir) {
        direction=dir;
        delta=0;
        swap=false;
        render();
    }
    for (const b of choices) b.onclick=()=>select(+b.dataset.choice);
    get("undo").onclick=()=>select(direction);
    get("swap").onclick=()=>{swap=!swap; render();};
    get("fill").onclick=()=>{
        delta=rows[index].id ? size(rows[index+direction]) : -size(rows[index]);
        render();
    };
    function render() {
        const focus=rows[index], other=rows[index+direction];
        const left=direction<0 ? other : focus, right=direction<0 ? focus : other;
        const result=direction && preview(left,right,delta*direction,swap);
        const dirty=delta!==0 || swap;
        get("error").textContent="";
        get("current").textContent=label(index,result ? result[direction<0 ? 1 : 0] : focus);
        for (const button of choices) {
            const dir=+button.dataset.choice, j=index+dir;
            button.hidden=!rows[j] || rows[j].end<=rows[j].start;
            if (button.hidden) continue;
            const chosen=dir===direction;
            button.disabled=dirty || !adjacent(rows,index,j);
            button.className=chosen ? "btn btn-primary" : "btn btn-outline-secondary";
            button.setAttribute("aria-pressed",String(chosen));
            button.textContent=(dir<0 ? "↑ " : "↓ ")+label(j,chosen ? result[dir<0 ? 0 : 1] : rows[j]);
        }
        get("pair").hidden=!direction;
        get("reset").hidden=!focus.id;
        get("reset").disabled=dirty;
        get("run").disabled=get("remove").disabled=dirty;
        get("save").disabled=!dirty;
        get("info").textContent=!direction ? labels.noPair
            : swap ? labels.reverse
            : delta ? name(delta>0 ? index+direction : index)+" → "+name(delta>0 ? index : index+direction)
                +" · "+window.dttDuration(Math.abs(delta)) : labels.unchanged;
        if (!direction) return;
        steps.forEach(({b,n})=>b.disabled=swap || !preview(left,right,(delta+n)*direction,false));
        get("fill").hidden=Boolean(focus.id && other.id);
        get("fill").disabled=swap;
        get("swap").textContent=direction<0 ? labels.up : labels.down;
        get("swap").disabled=dirty;
        get("undo").disabled=!dirty;
    }
    elements.forEach((el,i)=>{
        if (!el.querySelector("[data-adjust]")) return;
        el.addEventListener("click",event=>{
            if (event.target.closest("a,button:not([data-adjust]),input,label") || (!rows[i].id && !event.target.closest("[data-adjust]"))) return;
            if (window.getSelection()?.type==="Range") return;
            index=i;
            point=null;
            get("take").hidden=true;
            get("normal").hidden=false;
            const runs=get("run");
            runs.replaceChildren();
            rows.forEach((p,k)=>{
                if (p.id===rows[i].id && wholeRun(p) && size(p)<=p.basis.seconds)
                    runs.add(new Option(label(k,p),k));
            });
            runs.value=String(i);
            // Never default to another interval when the clicked one crosses the day boundary.
            get("single").hidden=runs.selectedIndex<0;
            const valid=[-1,1].filter(d=>adjacent(rows,i,i+d));
            select(valid.find(d=>rows[i+d].id) || valid[0] || 0);
            dialog.showModal();
        });
    });
    dialog.addEventListener("cancel",e=>{if(busy)e.preventDefault();});
    dialog.querySelectorAll("[data-cancel]").forEach(b=>b.onclick=()=>dialog.close());
    // A zero-duration entry is a destination, never a synthetic neighbour in the timeline.
    let point=null;
    const source=get("source");
    const takeSteps=steps.map(({n})=>{
        const b=document.createElement("button");
        b.type="button";
        b.className="btn btn-outline-primary px-1";
        b.textContent=(n<0?"−":"+")+(Math.abs(n)>=60 ? Math.abs(n)/60+"m" : Math.abs(n)+"s");
        b.onclick=()=>setAmount(amount()+n);
        get("take-steps").append(b);
        return {b,n};
    });
    const amount=()=>get("min").validity.valid && get("sec").validity.valid
        ? Number(get("min").value)*60 + Number(get("sec").value) : NaN;
    function setAmount(seconds) {
        get("min").value=Math.floor(seconds/60);
        get("sec").value=seconds%60;
        drawTake();
    }
    function drawTake() {
        const p=rows[source.value], seconds=amount();
        const interval=slice(p,seconds,get("tail").checked);
        get("origin").textContent=p ? label(+source.value,p) : "";
        const limit=p ? capacity(p) : 0;
        get("save").disabled=!interval;
        get("error").textContent="";
        get("all").disabled=!limit;
        for (const {b,n} of takeSteps)
            b.disabled=!Number.isInteger(seconds) || seconds+n<0 || seconds+n>limit;
        get("preview").textContent=!p ? get("take").dataset.emptyLabel
            : !interval ? "0 – "+window.dttDuration(limit)
            : name(+source.value)+" → "+point.title+"\n"+clock.format(interval.start)+" – "+
              clock.format(interval.end)+" · "+window.dttDuration(seconds)+"\n"+
              get("take").dataset.remaining+" "+window.dttDuration(size(p)-seconds);
    }
    for (const field of ["min","sec","head","tail"]) get(field).oninput=drawTake;
    get("all").onclick=()=>setAmount(capacity(rows[source.value]));
    get("clear").onclick=()=>setAmount(0);
    source.onchange=()=>setAmount(0);
    for (const el of document.querySelectorAll("#timeline-rows tr[data-point]")) {
        el.querySelector("[data-adjust]").onclick=()=>{
            point={id:el.dataset.coverageId,topic:el.dataset.topic,title:el.querySelector("a").textContent};
            get("normal").hidden=get("reset").hidden=true;
            get("take").hidden=false;
            get("target").textContent=point.title+" · "+day;
            get("tail").checked=true;
            source.replaceChildren();
            // Prefer the most recent timed activity before the point, keeping gaps selectable.
            let best=-1;
            const stamp=Number(el.dataset.timeStart);
            rows.forEach((p,i)=>{
                if (size(p)<1 || (p.id && (!wholeRun(p) || !capacity(p) ||
                        String(p.basis.topicId)===point.topicId)) ||
                        rows.some(q=>q!==p && overlap(q,p))) return;
                source.add(new Option(label(i,p),i));
                if (p.id && (!Number.isFinite(stamp) || p.start<=stamp)) best=i;
            });
            if (best>=0) source.value=String(best);
            setAmount(0);
            dialog.showModal();
        };
    }
    get("save").onclick=()=>{
        if (point) {
            const left=rows[source.value], seconds=amount(), tail=get("tail").checked;
            const part=slice(left,seconds,tail);
            if (part) submit({action:left.id?"SPLIT":"FILL",left,seconds,tail,
                topicId:point.topic,targetEntryId:point.id},part.start);
        } else {
            const j=index+direction;
            submit({action:swap?"SWAP":"SHIFT",left:rows[Math.min(index,j)],right:rows[Math.max(index,j)],
                seconds:delta*direction});
        }
    };
    get("remove").onclick=()=>{
        const i=Number(get("run").value);
        if (get("run").selectedIndex<0 || rows[i].id!==rows[index].id) return;
        if (confirm(get("remove").dataset.confirm+"\n\n"+label(i,rows[i])))
            submit({action:"REMOVE",left:rows[i]});
    };
    get("reset").onclick=()=>{
        const total=window.dttDuration(rows[index].basis.seconds);
        if (confirm(name(index)+" · "+total+"\n\n"+labels.confirmAll)) submit({action:"RESET",left:rows[index]});
    };
    async function submit(change,adjustedAt=change.left.start) {
        if (busy) return;
        const {left,right}=change;
        if (window.dttCountdown?.overlaps?.(left.start,(right||left).end)) {
            get("error").textContent="Finish the overlapping countdown first.";
            return;
        }
        busy=true;
        const buttons=[...dialog.querySelectorAll("button:enabled,input:enabled,select:enabled")];
        buttons.forEach(b=>b.disabled=true);
        try {
            const response=await window.dttSession.write(dialog.dataset.url,{
                method:"POST",headers:{"Content-Type":"application/json"},
                body:JSON.stringify({date:day,...change})
            });
            const result=await response.json();
            if (!response.ok || !result.saved) {
                get("error").textContent=result.message || "Refresh the report and try again.";
                return;
            }
            const url=new URL(location.href);
            url.searchParams.set("date",day);
            url.searchParams.set("adjustedAt",adjustedAt);
            location.replace(url);
        } catch {
            get("error").textContent="Save could not be confirmed. Refresh the report before retrying.";
        } finally {
            busy=false;
            buttons.forEach(b=>b.disabled=false);
        }
    }
    const url=new URL(location.href);
    if (url.searchParams.has("adjustedAt")) {
        const start=Number(url.searchParams.get("adjustedAt"));
        const row=elements.find(el=>+el.dataset.timeStart<=start && start<+el.dataset.timeEnd);
        if (row) {
            row.classList.add("table-success");
            row.scrollIntoView({block:"center"});
        }
        url.searchParams.delete("adjustedAt");
        history.replaceState(history.state,"",url);
    }
})();
