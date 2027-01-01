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
    if (typeof document === "undefined") { module.exports = { adjacent,preview }; return; }
    const dialog = document.getElementById("time-adjust");
    const get = key => dialog.querySelector("[data-"+key+"]");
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
    const name = i => elements[i].querySelector("a")?.textContent || "No record";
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
        get("save").disabled=!dirty;
        get("info").textContent=!direction ? "No unambiguous adjacent interval. Overlapping entries cannot be moved together."
            : swap ? "Preview · Keep both durations and reverse the order."
            : delta ? name(delta>0 ? index+direction : index)+" → "+name(delta>0 ? index : index+direction)
                +" · "+window.dttDuration(Math.abs(delta)) : "Preview · Nothing has been saved.";
        if (!direction) return;
        steps.forEach(({b,n})=>b.disabled=swap || !preview(left,right,(delta+n)*direction,false));
        get("fill").hidden=Boolean(focus.id && other.id);
        get("fill").disabled=swap;
        get("swap").textContent=direction<0 ? "↑ Move up" : "↓ Move down";
        get("swap").disabled=dirty;
        get("undo").disabled=!dirty;
    }
    elements.forEach((el,i)=>{
        if (!el.querySelector("[data-adjust]")) return;
        el.addEventListener("click",event=>{
            if (event.target.closest("a,button:not([data-adjust]),input,label") || (!rows[i].id && !event.target.closest("[data-adjust]"))) return;
            if (window.getSelection()?.type==="Range") return;
            index=i;
            const valid=[-1,1].filter(d=>adjacent(rows,i,i+d));
            select(valid.find(d=>rows[i+d].id) || valid[0] || 0);
            dialog.showModal();
        });
    });
    dialog.addEventListener("cancel",e=>{if(busy)e.preventDefault();});
    dialog.querySelectorAll("[data-cancel]").forEach(b=>b.onclick=()=>dialog.close());
    get("save").onclick=()=>submit(swap?"SWAP":"SHIFT");
    get("reset").onclick=()=>{
        const total=window.dttDuration(rows[index].basis.seconds);
        if (confirm("Clear ALL time for "+name(index)+" ("+total+")? All intervals, manual time and the time addition count will be cleared. Notes, status and files stay.")) submit("RESET");
    };
    async function submit(action) {
        if (busy) return;
        const j=action==="RESET" ? index : index+direction;
        const left=rows[Math.min(index,j)],right=index===j?null:rows[Math.max(index,j)];
        if (window.dttCountdown?.overlaps?.(left.start,(right||left).end)) {
            get("error").textContent="Finish the overlapping countdown first.";
            return;
        }
        busy=true;
        const buttons=[...dialog.querySelectorAll("button:enabled")];
        buttons.forEach(b=>b.disabled=true);
        try {
            const response=await window.dttSession.write(dialog.dataset.url,{
                method:"POST",headers:{"Content-Type":"application/json"},
                body:JSON.stringify({date:day,action,left,right,seconds:delta*direction})
            });
            const result=await response.json();
            if (!response.ok || !result.saved) {
                get("error").textContent=result.message || "Refresh the report and try again.";
                return;
            }
            const url=new URL(location.href);
            url.searchParams.set("date",day);
            url.searchParams.set("adjustedAt",left.start);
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
