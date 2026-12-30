// Input is freshly encoded by canvas, never the original attachment.
(() => {
    function join(...parts) {
        const result = new Uint8Array(parts.reduce((n, part) => n + part.length, 0));
        let at = 0;
        for (const part of parts) {
            result.set(part, at);
            at += part.length;
        }
        return result;
    }

    function jpeg(bytes, dpi) {
        // JFIF APP0, density unit 1 (dots per inch).
        const header = Uint8Array.of(255,224,0,16,74,70,73,70,0,1,1,1,dpi>>>8,dpi,dpi>>>8,dpi,0,0);
        if (bytes[0] !== 255 || bytes[1] !== 216) throw new Error("JPEG");
        if (bytes[2] === 255 && bytes[3] === 224 && bytes.length >= 20 &&
                bytes.slice(6,11).every((b,i) => b === header[i+4])) {
            bytes.set(header.subarray(11,16),13);
            return bytes;
        }
        return join(bytes.subarray(0,2),header,bytes.subarray(2));
    }

    function png(bytes, dpi) {
        // PNG pHYs contains pixels per metre. Replace any encoder density before IDAT.
        const phys = Uint8Array.of(0,0,0,9,112,72,89,115,0,0,0,0,0,0,0,0,1,0,0,0,0);
        const chunk = new DataView(phys.buffer);
        chunk.setUint32(8, Math.round(dpi / .0254));
        chunk.setUint32(12, chunk.getUint32(8));
        let crc = -1;
        for (const byte of phys.subarray(4,17)) {
            crc ^= byte;
            for (let i=0; i<8; i++) crc = (crc>>>1) ^ ((crc&1) ? 0xedb88320 : 0);
        }
        chunk.setUint32(17, ~crc);
        const input = new DataView(bytes.buffer, bytes.byteOffset, bytes.length);
        const parts = [bytes.subarray(0,8)];
        for (let pos=8; pos+12<=bytes.length;) {
            const end = pos + input.getUint32(pos) + 12;
            if (end > bytes.length) break;
            const type = input.getUint32(pos+4);
            if (type === 0x49444154) return join(...parts, phys, bytes.subarray(pos));
            if (type !== 0x70485973) parts.push(bytes.subarray(pos,end));
            pos = end;
        }
        throw new Error("PNG");
    }

    function density(bytes, format, dpi) {
        if (!Number.isInteger(dpi) || dpi < 1 || dpi > 65535) throw new RangeError("DPI");
        return format === "PNG" ? png(bytes,dpi) : jpeg(bytes,dpi);
    }

    if (typeof module !== "undefined") module.exports = density;
    else window.dttImageDensity = density;
})();
