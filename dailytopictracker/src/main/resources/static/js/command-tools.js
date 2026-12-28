(() => {
    // Offsets are UTF-16 offsets, as used by textarea.selectionStart and setRangeText.
    // Consume stable references before looking for quotes inside their escaped labels.
    const token = /\*\{#\d+\|(?:\\[^\r\n]|[^\\}\r\n])*\}|\*\{[^}\r\n]*\}|'\w[^'\r\n]*'|"|[+-]?[a-z]?(?:\d+(?:[.,]\d+)?|[.,]\d+)(?:x(?:\d+(?:[.,]\d+)?|[.,]\d+))?(?:\+[a-z]?(?:\d+(?:[.,]\d+)?|[.,]\d+)(?:x(?:\d+(?:[.,]\d+)?|[.,]\d+))?)*(?![\p{L}\p{N}_])|\*?\p{L}[\p{L}\p{M}\p{Nd}_]*(?:['’][\p{L}\p{M}\p{Nd}_]+)*|\S/gu;
    const gap = /^[ \t]+$/;
    const word = /^\*?\p{L}/u;
    const boundary = /(?<=[\p{Ll}\p{Nd}])(?=\p{Lu})|(?<=\p{Lu})(?=\p{Lu}\p{Ll})/gu;
    const key = text => text.normalize("NFC").toLowerCase().replace(/i\u0307|ı/g, "i").replace(/\s+/g, "");
    const number = /^[+-]?(?:\d+(?:[.,]\d+)?|[.,]\d+)$/;
    const term = /^([a-z]?)((?:\d+(?:[.,]\d+)?|[.,]\d+))(?:x(\d+(?:[.,]\d+)?|[.,]\d+))?$/;
    function terms(value) {
        const parts = value.split("+").map(item => item.match(term));
        return parts.every(Boolean) ? parts.map(m => ({ meal: m[1], grams: m[2], times: m[3] ?? "1" })) : null;
    }

    // Decimal button steps must not produce 0.30000000000000004 or scientific notation.
    function step(text, delta) {
        text = text.trim() || "0";
        if (!number.test(text) || text.length > 128) return null;
        const [whole, fraction = ""] = text.replace(/^[+-]/, "").split(/[.,]/);
        const scale = 10n ** BigInt(fraction.length);
        const value = BigInt(whole + fraction) * (text.startsWith("-") ? -1n : 1n) + BigInt(delta) * scale;
        const absolute = value < 0n ? -value : value;
        const rest = (absolute % scale).toString().padStart(fraction.length, "0").replace(/0+$/, "");
        return (value < 0n ? "-" : "") + (absolute / scale).toString() + (rest ? "." + rest : "");
    }

    function lex(text) {
        return [...text.matchAll(token)].map(m => {
            const raw = m[0];
            const type = raw.startsWith("*{") ? "ref" : raw === '"' ? "quote"
                : raw.startsWith("'") ? "date" : number.test(raw) || terms(raw) ? "amount"
                : word.test(raw) ? "word" : "other";
            return { raw, type, start: m.index, end: m.index + raw.length };
        });
    }
    function initial(text, toggle) {
        const [ch] = text;
        const upper = ch.toLocaleUpperCase("tr");
        return (toggle && upper === ch ? ch.toLocaleLowerCase("tr") : upper) + text.slice(ch.length);
    }

    function edit(text, start, end, action) {
        const line = start === 0 ? 0 : text.lastIndexOf("\n", start - 1) + 1;
        const next = text.indexOf("\n", start);
        const tokens = lex(text.slice(line, next < 0 ? undefined : next));
        start -= line;
        end -= line;
        const index = tokens.findIndex(t => t.start <= start && start < t.end && t.type !== "other" && t.type !== "quote");
        const pos = index >= 0 ? index : tokens.findIndex(t => t.end === start && !["other","quote"].includes(t.type));
        const item = tokens[pos];
        const replace = (a, b, value) => ({ start: line + a, end: line + b, value });
        if (action === "quote") {
            const quotes = tokens.filter(t => t.type === "quote");
            if (quotes.length % 2) return null;
            for (let i = 0; i < quotes.length; i += 2) {
                const a = quotes[i].start, b = quotes[i + 1].end;
                if (a <= start && end <= b && (start < b || !item))
                    return replace(a, b, text.slice(line + a + 1, line + b - 1));
                if (start < b && end > a) return null;
            }
            if (end > start) {
                if (line + end > (next < 0 ? text.length : next) || tokens.some(t =>
                    t.start < end && t.end > start && (t.type === "date" || t.start < start || t.end > end))) return null;
            } else {
                if (!item || !["word","ref","amount"].includes(item.type)) return null;
                const right = tokens[pos + 1], left = tokens[pos - 1];
                start = item.start;
                end = item.end;
                if (item.type === "amount" && ["word","ref"].includes(left?.type)) start = left.start;
                else if (right?.type === "amount") end = right.end;
            }
            return replace(start, end, '"' + text.slice(line + start, line + end) + '"');
        }
        if (item?.type !== "word") return null;
        const from = item.start + Number(item.raw.startsWith("*"));
        const raw = item.raw.slice(from - item.start);
        if (action === "join") {
            const right = tokens[pos + 1];
            if (right?.type !== "word" || right.raw.startsWith("*") ||
                !gap.test(text.slice(line + item.end, line + right.start))) return null;
            return replace(from, right.end, raw + initial(right.raw, false));
        }
        const value = action === "split" ? raw.replace(boundary, " ") : initial(raw, true);
        return value === raw ? null : replace(from, item.end, value);
    }

    function catalog(rows) {
        const names = new Map(), byId = new Map(), prefixes = new Set();
        for (const row of rows) {
            const name = key(row.name);
            if (!name) continue;
            byId.set(String(row.id), row);
            if (!names.has(name)) names.set(name, []);
            names.get(name).push(row);
            for (let i = 1; i < name.length && i < 256; i++) prefixes.add(name.slice(0, i));
        }
        return { names, byId, prefixes };
    }
    function reference(topic) {
        return "*{#" + topic.id + "|" + topic.name.replace(/[\r\n\v\f\u0085\u2028\u2029]+/g, " ").replace(/[\\}]/g, "\\$&") + "}";
    }
    function recognize(text, tokens, start, db) {
        const first = tokens[start];
        if (!first) return null;
        if (first.type === "ref") {
            const id = first.raw.match(/^\*\{#(\d+)\|/)?.[1];
            const rows = id ? null : db.names.get(key(first.raw.slice(2, -1)));
            if (rows?.length > 1) return { topic: null };
            const topic = id ? db.byId.get(id) : rows?.[0];
            return topic ? { topic, label: first.raw, end: start } : null;
        }
        if (first.type !== "word" && !(first.type === "amount" && /^\p{L}/u.test(first.raw))) return null;
        let found = null, name = "";
        for (let i = start; i < tokens.length; i++) {
            const t = tokens[i];
            if (i > start && (t.type !== "word" || t.raw.startsWith("*") ||
                !gap.test(text.slice(tokens[i-1].end, t.start)))) break;
            name += key(t.raw.replace(/^\*/, ""));
            const rows = db.names.get(name);
            if (rows) {
                const raw = text.slice(first.start, t.end);
                // Do not guess between duplicate names. The existing topic picker inserts explicit IDs.
                const exact = rows.filter(row => row.name === raw);
                const topic = rows.length === 1 ? rows[0] : exact.length === 1 ? exact[0] : null;
                const label = topic && rows.length > 1 ? reference(topic)
                    : !topic || first.raw.startsWith("*") && i === start ? raw
                    : i === start && !/['’]/.test(raw) ? initial(raw, false) : reference(topic);
                found = { topic, label, end: i };
            }
            if (!db.prefixes.has(name) || first.raw.startsWith("*")) break;
        }
        return found;
    }

    function prepare(text, db) {
        const tokens = lex(text), items = [];
        let normalized = "", offset = 0, ambiguous = false, orphan = false;
        for (let i = 0; i < tokens.length; i++) {
            const opening = tokens[i];
            const quoted = opening.type === "quote";
            let last = i, value = "";
            if (quoted) {
                while (++last < tokens.length && tokens[last].type !== "quote") {}
                if (last >= tokens.length) break;
            }
            const match = recognize(text, tokens, i + Number(quoted), db);
            if (!match || !match.topic) {
                if (match && !match.topic) ambiguous = true;
                if (!quoted && opening.type === "amount") orphan = true;
                i = last;
                continue;
            }
            const right = tokens[match.end + 1];
            const tail = tokens[match.end].end;
            if (quoted) {
                // A quoted shared note or a multi-topic note must remain byte for byte intact.
                const rest = text.slice(tail, tokens[last].start).trim();
                if (match.end >= last || (rest && !number.test(rest) && !terms(rest))) {
                    i = last;
                    continue;
                }
                value = rest;
            } else {
                last = match.end;
                if (right?.type === "amount" && gap.test(text.slice(tail, right.start))) {
                    value = right.raw;
                    // Never silently take only the first part of a mistyped expression.
                    if (/^[+\-x×]|^[.,]\d/.test(text.slice(right.end))) orphan = true;
                    last++;
                } else if (right && gap.test(text.slice(tail, right.start)) &&
                    /^(?:[+-]|[a-z]?\d)/i.test(right.raw) && !db.names.has(key(right.raw))) {
                    orphan = true;
                }
            }
            const end = tokens[last].end;
            const item = { start: opening.start, end, topic: match.topic, label: match.label, value };
            items.push(item);
            normalized += text.slice(offset, opening.start) + render(item, value);
            offset = end;
            i = last;
        }
        return { items, text: normalized + text.slice(offset), ambiguous, orphan };
    }
    function render(item, value) {
        return '"' + item.label + (value ? " " + value : "") + '"';
    }
    const tools = { edit, catalog, prepare, render, reference, number, terms, step };
    if (typeof document === "undefined") module.exports = tools;
    else window.dttCommandTools = tools;
})();
