/* 共通メニュー、ニュース開閉、表の横スクロール案内を制御します。 */
(() => {
    "use strict";

    // 共通レイアウトに必要な要素がそろわない画面では初期化を終了します。
    const header = document.querySelector(".app-header");
    const menuButton = document.querySelector(".app-menu-toggle");
    const newsButton = document.querySelector(".app-news-toggle");
    const sidebar = document.getElementById("app-sidebar");
    const newsList = document.getElementById("app-news-list");
    const page = document.querySelector(".app-layout");
    const mobile = window.matchMedia("(max-width: 768px)");
    if (!header || !menuButton || !newsButton || !sidebar || !newsList || !page) return;

    // 初期化後にだけ操作ボタンとモバイル折りたたみを有効にします。
    page.classList.add("layout-enhanced");
    menuButton.hidden = false;
    newsButton.hidden = false;

    // 開閉状態とアクセシビリティ属性を同時に更新します。
    const setMenuOpen = (open, restoreFocus = false) => {
        sidebar.hidden = mobile.matches && !open;
        menuButton.setAttribute("aria-expanded", String(open));
        menuButton.setAttribute("aria-label", open ? "メニューを閉じる" : "メニューを開く");
        menuButton.textContent = open ? "×" : "☰";
        if (!open && restoreFocus) menuButton.focus();
    };
    const setNewsOpen = (open, restoreFocus = false) => {
        newsList.hidden = mobile.matches && !open;
        newsButton.setAttribute("aria-expanded", String(open));
        if (!open && restoreFocus) newsButton.focus();
    };

    // モバイル初期表示では両方を閉じ、PCでは常時表示します。
    const resetForViewport = () => {
        const focusWasInMenu = sidebar.contains(document.activeElement);
        const focusWasInNews = newsList.contains(document.activeElement);
        setMenuOpen(false, mobile.matches && focusWasInMenu);
        setNewsOpen(false, mobile.matches && focusWasInNews);
    };
    resetForViewport();

    // メニューを開くとニュースを閉じ、同時に展開しない状態を保ちます。
    menuButton.addEventListener("click", () => {
        const open = menuButton.getAttribute("aria-expanded") !== "true";
        if (open) setNewsOpen(false);
        setMenuOpen(open);
    });

    // ニュースを開くとメニューを閉じ、同時に展開しない状態を保ちます。
    newsButton.addEventListener("click", () => {
        const open = newsButton.getAttribute("aria-expanded") !== "true";
        if (open) setMenuOpen(false);
        setNewsOpen(open);
    });

    // Escapeキーで開いている領域を閉じ、操作ボタンへフォーカスを戻します。
    document.addEventListener("keydown", (event) => {
        if (event.key !== "Escape" || !mobile.matches) return;
        if (menuButton.getAttribute("aria-expanded") === "true") {
            setMenuOpen(false, true);
        } else if (newsButton.getAttribute("aria-expanded") === "true") {
            setNewsOpen(false, true);
        }
    });

    // 画面幅をまたいだときは開閉をリセットし、非表示部品にフォーカスを残しません。
    mobile.addEventListener("change", resetForViewport);

    // 実際にはみ出すデータ表にだけ、横スクロール操作の案内を追加します。
    const updateTableHint = (region) => {
        const table = region.querySelector("table");
        if (!table) return;
        let hint = region.previousElementSibling;
        if (!hint?.classList.contains("app-table-scroll-hint")) {
            hint = document.createElement("p");
            hint.className = "app-table-scroll-hint";
            hint.textContent = "表は左右にスクロールできます。";
            region.before(hint);
        }
        hint.classList.toggle("is-visible", mobile.matches && region.scrollWidth > region.clientWidth + 1);
    };
    const tableRegions = [...document.querySelectorAll(".app-table-scroll:not(.postseason-bracket-scroll)")];
    tableRegions.forEach(updateTableHint);
    if ("ResizeObserver" in window) {
        const tableObserver = new ResizeObserver((entries) => entries.forEach(({ target }) => updateTableHint(target)));
        tableRegions.forEach((region) => tableObserver.observe(region));
    }
    window.addEventListener("resize", () => tableRegions.forEach(updateTableHint), { passive: true });
})();
