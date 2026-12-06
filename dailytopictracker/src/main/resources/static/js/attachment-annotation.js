import { uploadAttachment } from "./attachment-upload.js";

const form = document.getElementById("attachment-annotation");
const canvas = form.querySelector("canvas");
const context = canvas.getContext("2d");
const color = form.querySelector("input[type='color']");
const undo = form.querySelector("[data-undo]");
const save = form.querySelector("button[type='submit']");
const status = form.querySelector("[data-annotation-status]");
const original = new Image();
const strokes = [];
let active;
let saving = false;

function point(event) {
    const bounds = canvas.getBoundingClientRect();
    return [(event.clientX - bounds.left) * canvas.width / bounds.width,
        (event.clientY - bounds.top) * canvas.height / bounds.height];
}

function line(from, to, ink) {
    context.strokeStyle = ink;
    context.lineWidth = Math.max(3, canvas.width / 250);
    context.lineCap = "round";
    context.beginPath();
    context.moveTo(...from);
    context.lineTo(...to);
    context.stroke();
}

function refreshControls() {
    undo.disabled = save.disabled = saving || Boolean(active) || !strokes.length;
}

function redraw() {
    context.clearRect(0, 0, canvas.width, canvas.height);
    context.drawImage(original, 0, 0, canvas.width, canvas.height);
    for (const stroke of strokes) {
        let previous = stroke.points[0];
        for (const current of stroke.points) {
            line(previous, current, stroke.ink);
            previous = current;
        }
    }
}

original.src = form.dataset.image;
try {
    await original.decode();
    const scale = Math.min(1, 2400 / Math.max(original.naturalWidth, original.naturalHeight));
    canvas.width = Math.max(1, Math.round(original.naturalWidth * scale));
    canvas.height = Math.max(1, Math.round(original.naturalHeight * scale));
    redraw();
    status.textContent = "Draw with a pointer or finger. Saving adds a separate PNG attachment.";
} catch {
    status.textContent = "This image could not be opened for markup.";
    canvas.hidden = true;
}

canvas.addEventListener("pointerdown", event => {
    if (canvas.hidden || !original.naturalWidth || active || saving || event.button !== 0) return;
    canvas.setPointerCapture(event.pointerId);
    const first = point(event);
    active = { id: event.pointerId, ink: color.value, points: [first] };
    strokes.push(active);
    line(first, first, active.ink);
    refreshControls();
});

canvas.addEventListener("pointermove", event => {
    if (active?.id !== event.pointerId) return;
    const current = point(event);
    line(active.points.at(-1), current, active.ink);
    active.points.push(current);
});

canvas.addEventListener("lostpointercapture", event => {
    if (active?.id !== event.pointerId) return;
    active = null;
    refreshControls();
});

undo.addEventListener("click", () => {
    strokes.pop();
    redraw();
    refreshControls();
});

form.addEventListener("submit", async event => {
    event.preventDefault();
    if (save.disabled) return;
    saving = true;
    refreshControls();
    status.textContent = "Saving…";
    try {
        const blob = await new Promise(resolve => canvas.toBlob(resolve, "image/png"));
        if (!blob || blob.size > Number(form.dataset.limit) * 1024 * 1024) {
            status.textContent = "The annotated image is larger than the per-file limit.";
            return;
        }
        const name = form.dataset.name.replace(/\.[^.]+$/, "").slice(0, 230) + "-annotated.png";
        const attachment = await uploadAttachment(form, new File([blob], name, { type: "image/png" }));
        const preview = new URL(form.dataset.attachmentPrefix + attachment.id, location.href);
        if (form.dataset.editReturn) preview.searchParams.set("editReturn", form.dataset.editReturn);
        location.assign(preview);
    } catch {
        status.textContent = "Could not save the annotated copy. Try again.";
    } finally {
        saving = false;
        refreshControls();
    }
});
