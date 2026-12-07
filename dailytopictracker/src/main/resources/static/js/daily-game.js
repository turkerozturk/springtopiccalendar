(() => {
    const controls = document.querySelector("#statusModal");
    if (!controls || !window.dttCountdown) return;
    const { entryId, topicId, localDate, title, countdownSeconds, alarmSound } = controls.dataset;
    window.dttCountdown.setEntry({
        id: Number(entryId), topicId: Number(topicId), localDate, title,
        countdownSeconds: Number(countdownSeconds), alarmSound
    });
})();
