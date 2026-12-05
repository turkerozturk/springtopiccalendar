class DictationCapture extends AudioWorkletProcessor {
    constructor() {
        super();
        this.samples = new Float32Array(4096);
        this.offset = 0;
        this.port.onmessage = () => {
            this.port.postMessage(this.samples.slice(0, this.offset));
            this.port.postMessage(null);
        };
    }

    process(inputs) {
        const channel = inputs[0]?.[0];
        if (!channel) return true;
        this.samples.set(channel, this.offset);
        this.offset += channel.length;
        if (this.offset === this.samples.length) {
            this.port.postMessage(this.samples);
            this.offset = 0;
        }
        return true;
    }
}
registerProcessor("dtt-dictation", DictationCapture);
