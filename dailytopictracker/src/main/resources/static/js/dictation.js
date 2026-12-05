(() => {
    if (window.dttDictationLoaded) return;
    window.dttDictationLoaded = true;

    const sampleRate = 16000;
    const maxSeconds = 60;
    let active;

    function status(recording, text) {
        recording.button.parentElement.querySelector("[data-dictation-status]").textContent = text;
    }

    function releaseMicrophone(recording) {
        clearTimeout(recording.timeout);
        recording.stream?.getTracks().forEach(track => track.stop());
        if (recording.context && recording.context.state !== "closed") void recording.context.close().catch(() => {});
    }

    function complete(recording, message = "") {
        releaseMicrophone(recording);
        if (active !== recording) return;
        active = null;
        recording.button.disabled = false;
        recording.button.textContent = "Dictate";
        recording.button.setAttribute("aria-pressed", "false");
        status(recording, message);
    }

    async function toPcm(recording) {
        const frames = recording.frames;
        if (frames === 0) return new ArrayBuffer(0);
        const sourceRate = recording.context.sampleRate;
        const length = Math.min(sampleRate * maxSeconds, Math.floor(frames * sampleRate / sourceRate));
        const offline = new OfflineAudioContext(1, length, sampleRate);
        const buffer = offline.createBuffer(1, frames, sourceRate);
        let offset = 0;
        for (const chunk of recording.chunks) {
            buffer.copyToChannel(chunk, 0, offset);
            offset += chunk.length;
        }
        const source = offline.createBufferSource();
        source.buffer = buffer;
        source.connect(offline.destination);
        source.start();
        const resampled = (await offline.startRendering()).getChannelData(0);
        const bytes = new DataView(new ArrayBuffer(length * 2));
        for (let index = 0; index < length; index++) {
            const value = Math.max(-1, Math.min(1, resampled[index]));
            bytes.setInt16(index * 2, value < 0 ? value * 32768 : value * 32767, true);
        }
        return bytes.buffer;
    }

    function withSpacing(value, position, text) {
        const before = value.slice(0, position);
        const after = value.slice(position);
        return (before && !/\s$/.test(before) ? " " : "") + text +
            (after && !/^[\s.,!?;:)]/.test(after) ? " " : "");
    }

    function insert(target, text) {
        const editor = target.dttCodeMirror;
        if (editor) {
            const position = editor.getCursor("to");
            editor.replaceRange(withSpacing(editor.getValue(), editor.indexFromPos(position), text), position, position, "+input");
            editor.focus();
        } else {
            const position = target.selectionEnd;
            target.setRangeText(withSpacing(target.value, position, text), position, position, "end");
            target.dispatchEvent(new Event("input", { bubbles: true }));
            target.focus();
        }
    }

    async function transcribe(recording) {
        releaseMicrophone(recording);
        const { button, target } = recording;
        try {
            const pcm = await toPcm(recording);
            if (active !== recording) return;
            if (!pcm.byteLength) {
                complete(recording, "No audio recorded.");
                return;
            }
            const response = await fetch(button.dataset.dictationUrl, {
                method: "POST",
                signal: recording.abort.signal,
                headers: { "Content-Type": "application/octet-stream", [button.dataset.csrfHeader]: button.dataset.csrfToken },
                body: pcm
            });
            if (!response.ok || response.redirected) throw new Error("Dictation unavailable");
            const { text } = await response.json();
            if (active !== recording) return;
            if (text && target.isConnected) insert(target, text);
            complete(recording, text ? "Dictation complete." : "No speech recognized.");
        } catch {
            complete(recording, "Dictation unavailable. Check the Vosk model in Settings.");
        }
    }

    function stop(recording) {
        if (recording.button.disabled) return;
        recording.button.disabled = true;
        recording.button.setAttribute("aria-pressed", "false");
        status(recording, "Transcribing…");
        recording.capture.port.postMessage("flush");
        clearTimeout(recording.timeout);
        recording.timeout = setTimeout(() => {
            recording.abort.abort();
            complete(recording, "Dictation timed out.");
        }, 30000);
    }

    async function start(button, target) {
        const recording = { button, target, chunks: [], frames: 0, abort: new AbortController() };
        active = recording;
        button.disabled = true;
        status(recording, "Opening microphone…");
        try {
            if (!navigator.mediaDevices?.getUserMedia || !window.AudioWorkletNode) {
                complete(recording, "Dictation requires a browser microphone on HTTPS or localhost.");
                return;
            }
            recording.context = new AudioContext();
            const ready = recording.context.resume();
            ready.catch(() => {});
            recording.stream = await navigator.mediaDevices.getUserMedia({
                audio: { channelCount: 1, echoCancellation: true, noiseSuppression: true }
            });
            if (active !== recording) {
                releaseMicrophone(recording);
                return;
            }
            await ready;
            await recording.context.audioWorklet.addModule(button.dataset.workletUrl);
            if (active !== recording) return;
            const input = recording.context.createMediaStreamSource(recording.stream);
            recording.capture = new AudioWorkletNode(recording.context, "dtt-dictation",
                { channelCount: 1, channelCountMode: "explicit" });
            recording.capture.port.onmessage = event => {
                if (active !== recording) return;
                if (event.data === null) {
                    void transcribe(recording);
                    return;
                }
                const available = maxSeconds * recording.context.sampleRate - recording.frames;
                const samples = event.data.subarray(0, available);
                recording.chunks.push(samples);
                recording.frames += samples.length;
                if (available <= samples.length) stop(recording);
            };
            input.connect(recording.capture).connect(recording.context.destination);
            button.textContent = "Stop dictation";
            button.setAttribute("aria-pressed", "true");
            button.disabled = false;
            status(recording, "Listening…");
            recording.timeout = setTimeout(() => stop(recording), maxSeconds * 1000);
        } catch {
            complete(recording, "Could not start the microphone. Check browser permissions.");
        }
    }

    function cancel() {
        if (!active) return;
        active.abort.abort();
        complete(active);
    }

    document.addEventListener("click", event => {
        const button = event.target.closest("[data-dictation-target]");
        if (!button) return;
        if (active?.button === button) {
            stop(active);
            return;
        }
        const target = document.getElementById(button.dataset.dictationTarget);
        if (!target || target.disabled || target.readOnly) return;
        cancel();
        void start(button, target);
    });
    document.addEventListener("hide.bs.modal", event => {
        if (active && event.target.contains(active.target)) cancel();
    });
    document.addEventListener("submit", event => {
        if (active && event.target.contains(active.target)) cancel();
    });
    const treePanel = document.getElementById("topic-tree-panel");
    if (treePanel) {
        new MutationObserver(() => {
            if (active && !active.target.isConnected) cancel();
        }).observe(treePanel, { childList: true });
    }
    window.addEventListener("pagehide", cancel);
})();
