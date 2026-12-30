(() => {
    const sheet = document.getElementById("sheet");
    const fields = window.foodFields;
    const labels = sheet.dataset, ui = document.getElementById("food-fields").dataset;
    const tbody = sheet.querySelector("tbody"), status = sheet.querySelector("[data-status]");
    const search = sheet.querySelector("input"), filter = sheet.querySelector("select");
    const nameDialog = document.getElementById("sheet-topic");
    const categoryDialog = document.getElementById("sheet-category");
    const headers = [...sheet.querySelectorAll("th")];
    const columns = headers.slice(4).map(th => th.dataset.key);
    const collator = new Intl.Collator(document.documentElement.lang,{numeric:true,sensitivity:"base"});
    const fold = text => String(text).toLowerCase().normalize("NFD").replace(/\p{M}/gu,"").replaceAll("ı","i");
    const terms = text => fold(text).trim().split(/\s+/);
    const categoryLabel = item => [item.groupName,item.name].filter(Boolean).join(" / ");
    const categories = new Map();
    let rows = [], sort = "name", direction = 1, pending = false, cell;

    function button(text, title, action, icon) {
        const element = document.createElement("button");
        element.type = "button";
        element.title = title;
        element.setAttribute("aria-label",title);
        if (icon) {
            const i = document.createElement("i");
            i.className = "fa-solid fa-" + icon;
            element.append(i);
        }
        element.append(text);
        if (action) element.onclick = action;
        return element;
    }
    function message(text, error = false) {
        status.classList.toggle("text-danger",error);
        status.textContent = text;
    }
    async function save(row, field, value) {
        const original = String(row.topic[field]);
        if (original === String(value)) return;
        if (pending) throw new Error(ui.wait);
        pending = true;
        message(ui.wait);
        try {
            const response = await window.dttSession.write(labels.url+"/"+row.topic.id, {
                method:"POST", headers:{"Content-Type":"application/json"},
                body:JSON.stringify({field,original,value:String(value)})
            });
            if (response.status !== 204) throw new Error(response.status === 409 ? labels.conflict : ui.failed);
            row.topic[field] = value;
            row.values = fields.read(row.topic.description).values;
            message(labels.saved + " · " + row.topic.name);
        } catch (e) {
            if (e instanceof window.dttSession.SessionExpired)
                window.dttSession.notice(e,document.querySelector("dialog[open]") || sheet);
            message(e.message || ui.failed,true);
            throw e;
        } finally { pending = false; }
    }
    function editTopic(row) {
        const form = nameDialog.querySelector("form");
        const field = form.elements.title;
        const error = form.querySelector('[role="alert"]');
        field.value = row.topic.name;
        error.textContent = "";
        form.onsubmit = async event => {
            event.preventDefault();
            if (!field.value.trim()) { field.focus(); return; }
            form.inert = true;
            try {
                await save(row,"name",field.value.trim());
                nameDialog.close();
                paint(row);
            } catch (e) { error.textContent = e.message || ui.failed; }
            finally { form.inert = false; }
        };
        nameDialog.showModal();
        field.select();
    }

    function category(row) {
        const input = categoryDialog.querySelector("input"), list = categoryDialog.querySelector(".list-group");
        const error = categoryDialog.querySelector('[role="alert"]');
        categoryDialog.querySelector("strong").textContent = row.topic.name;
        error.textContent = input.value = "";
        function render() {
            const query = terms(input.value);
            list.replaceChildren();
            categories.forEach((name,id) => {
                if (!query.every(term => fold(name).includes(term))) return;
                const option = button(name,name,async () => {
                    categoryDialog.inert = true;
                    try {
                        await save(row,"category",id);
                        categoryDialog.close();
                        paint(row);
                    } catch (e) { error.textContent = e.message || ui.failed; }
                    finally { categoryDialog.inert = false; }
                });
                option.className = "list-group-item list-group-item-action" + (row.topic.category === id ? " active" : "");
                list.append(option);
            });
            list.scrollTop = 0;
        }
        input.oninput = render;
        input.onkeydown = e => {
            if (e.key === "Enter" && list.childElementCount === 1) list.firstChild.click();
        };
        render();
        categoryDialog.showModal();
        input.focus();
    }
    for (const dialog of [nameDialog,categoryDialog]) {
        dialog.querySelector("button").onclick = () => dialog.close();
        dialog.oncancel = event => { if (pending) event.preventDefault(); };
    }

    function nutrition(row, files) {
        fields.open({
            id:row.topic.id, name:row.topic.name, text:row.topic.description,
            help:labels.hint, saveLabel:labels.save,
            onFiles: count => {
                row.files = count;
                row.tr.querySelector(".sheet-file").lastChild.textContent = " " + count;
            },
            async save(description) {
                await save(row,"description",description);
                paint(row);
            }
        });
        if (files) document.querySelector("#food-fields [data-files]").scrollIntoView({block:"nearest"});
    }

    function inline(row, key, td) {
        const input = document.createElement("input"), area = document.createElement("div");
        area.className = "sheet-inline";
        const prior = row.values[key] || "";
        const title = headers[td.cellIndex].textContent;
        cell = { changed: () => input.value !== prior, cancel };
        input.value = prior;
        input.className = "form-control form-control-sm";
        input.setAttribute("aria-label",title);
        if (!["barcode","price-date"].includes(key)) input.inputMode = "decimal";
        function cancel() {
            if (pending) return;
            cell = null;
            paintValue(row,key,td);
            message("");
        }
        async function commit(next) {
            if (pending) return;
            area.inert = true;
            try {
                const description = fields.apply(row.topic.description,{[key]:input.value});
                await save(row,"description",description);
                cell = null;
                paintValue(row,key,td);
                if (next) {
                    const col = columns.indexOf(key) + next;
                    const target = col < 0 ? row.tr.previousElementSibling : col >= columns.length ? row.tr.nextElementSibling : row.tr;
                    const offset = (col + columns.length) % columns.length;
                    target?.cells[4+offset].querySelector("button").click();
                }
            } catch (e) {
                message(e.message === key ? ui.invalid : e.message || ui.failed,true);
                area.inert = false;
                input.focus();
            }
        }
        input.onkeydown = event => {
            if (event.key === "Escape") { event.preventDefault(); cancel(); }
            if (["Enter","Tab"].includes(event.key)) {
                event.preventDefault();
                void commit(event.key === "Tab" ? (event.shiftKey ? -1 : 1) : 0);
            }
        };
        area.append(input,button("✓",labels.save,()=>commit(0)),button("×",labels.cancel,cancel));
        td.replaceChildren(area);
        input.scrollIntoView({block:"nearest",inline:"nearest"});
        input.select();
    }
    // Don't drop a pending cell when changing rows, filters or dialogs.
    function leave() {
        if (pending || cell?.changed() && !confirm(ui.discard)) return false;
        cell?.cancel();
        return true;
    }
    sheet.addEventListener("click", event => {
        if (!cell || event.target.closest(".sheet-inline")) return;
        if (!leave()) { event.preventDefault(); event.stopPropagation(); }
    },true);
    window.addEventListener("beforeunload", e => {
        if (pending || cell?.changed()) { e.preventDefault(); e.returnValue = ""; }
    });

    function paintValue(row,key,td) {
        const text = row.values[key] || "—";
        const title = headers[td.cellIndex].textContent + " · " + row.topic.name;
        td.replaceChildren(button(text,title,()=>inline(row,key,td)));
    }
    function paint(row) {
        const {tr,topic} = row;
        tr.replaceChildren();
        const name = document.createElement("div");
        name.className = "sheet-name";
        name.append(button(topic.name || "#"+topic.id, labels.edit+" · #"+topic.id,()=>editTopic(row)),
            button("",labels.nutrition,()=>nutrition(row,false),"sliders"));
        tr.insertCell().append(name);
        const file = button(" "+row.files,labels.files,()=>nutrition(row,true),"paperclip");
        file.className = "sheet-file";
        tr.insertCell().append(file);
        const group = categories.get(topic.category) || "#"+topic.category;
        tr.insertCell().append(button(group,group,()=>category(row)));
        const tags = document.createElement("div"), ul = document.createElement("ul");
        tags.className = "sheet-tag";
        const manage = button("",labels.tags,null,"tags");
        manage.dataset.topicDialogTitle = labels.tags;
        manage.dataset.topicDialogUrl = labels.topics+"/"+topic.id+"/quick-tags";
        ul.dataset.topicTagList = topic.id;
        for (const tag of row.tags) {
            const li = document.createElement("li");
            li.textContent = tag;
            ul.append(li);
        }
        tags.append(manage,ul);
        tr.insertCell().append(tags);
        for (const key of columns) paintValue(row,key,tr.insertCell());
    }

    function value(row) {
        if (sort === "files") return row.files;
        if (sort === "name") return row.topic.name;
        if (sort === "tags") return row.tags.join(" ");
        if (sort === "category") return categories.get(row.topic.category) || "";
        const raw = row.values[sort];
        if (raw == null || ["barcode","price-date"].includes(sort)) return raw || "";
        return Number(raw.replace(",","."));
    }
    function render() {
        const query = terms(search.value);
        const shown = rows.filter(row => {
            if (filter.value === "energy" && row.values.kcal) return false;
            if (filter.value === "barcode" && row.values.barcode) return false;
            if (filter.value === "files" && row.files) return false;
            const key = fold([row.topic.name,"#"+row.topic.id,categories.get(row.topic.category),...row.tags,row.values.barcode].join(" "));
            return query.every(term => key.includes(term));
        });
        shown.sort((a,b) => {
            const x = value(a), y = value(b);
            if (x === "" && y !== "") return 1;
            if (y === "" && x !== "") return -1;
            return direction*(typeof x === "number" && typeof y === "number" ? x-y : collator.compare(x,y))
                || collator.compare(a.topic.name,b.topic.name);
        });
        for (const th of headers) th.setAttribute("aria-sort",th.dataset.key !== sort ? "none" : direction > 0 ? "ascending" : "descending");
        sheet.querySelector("[data-count]").textContent = shown.length+" / "+rows.length;
        tbody.replaceChildren(...shown.map(row => row.tr));
        sheet.querySelector(".sheet-scroll").scrollTop = 0;
    }
    headers.forEach(th => th.replaceChildren(button(th.textContent,th.textContent,() => {
        direction = sort === th.dataset.key ? -direction : 1;
        sort = th.dataset.key;
        render();
    })));
    search.oninput = filter.onchange = () => { if (leave()) render(); };
    document.addEventListener("dtt-topic-tags-saved", event => {
        const row = rows.find(r => String(r.topic.id) === event.detail.topicId);
        if (row) row.tags = [...row.tr.querySelectorAll("li")].map(li => li.textContent);
    });
    async function load() {
        const response = await fetch(labels.url+"/rows",{cache:"no-store",redirect:"error"});
        if (!response.ok) throw new Error();
        const data = await response.json();
        data.categories.sort((a,b) => collator.compare(a.groupName,b.groupName) || collator.compare(a.name,b.name))
            .forEach(item => categories.set(item.id,categoryLabel(item)));
        rows = data.rows;
        rows.forEach(row => {
            row.tr = document.createElement("tr");
            row.values = fields.read(row.topic.description).values;
            paint(row);
        });
        render();
        message("");
    }
    load().catch(()=>message(ui.failed,true));
})();
