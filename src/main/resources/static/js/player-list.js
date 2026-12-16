// 通常のフォーム送信を維持し、取得中の重複操作だけを抑止します。
(() => {
    const toolbar = document.querySelector(".player-list");
    const message = document.querySelector(".player-list .players-busy");
    if (!toolbar || !message) return;

    function setBusy(busy) {
        toolbar.setAttribute("aria-busy", String(busy));
        toolbar.querySelectorAll("button[type=submit]").forEach(button => { button.disabled = busy; });
        message.hidden = !busy;
    }

    toolbar.addEventListener("submit", event => {
        if (!message.hidden) {
            event.preventDefault();
            return;
        }
        setBusy(true);
    });
    window.addEventListener("pageshow", () => setBusy(false));
})();
