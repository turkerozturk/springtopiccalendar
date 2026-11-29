window.dttEntityIcon = (key, imageUrl) => {
    if (!key) return null;
    if (key.includes(":")) {
        const image = document.createElement("img");
        image.className = "dtt-icon-glyph";
        image.src = imageUrl + "?" + new URLSearchParams({ key });
        image.alt = "";
        image.decoding = "async";
        return image;
    }
    const glyph = document.createElement("i");
    glyph.className = "dtt-icon-glyph fa-solid fa-" + key;
    glyph.setAttribute("aria-hidden", "true");
    return glyph;
};
