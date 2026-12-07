/* 球団一覧の絞り込み、件数表示、URL、詳細リンクを同期します。 */
(() => {
    "use strict";

    // 絞り込み用の画面要素を取得し、対象画面以外では何もしません。
    const form = document.getElementById("team-filter-form");
    const leagueFilter = document.getElementById("league-filter");
    const divisionFilter = document.getElementById("division-filter");
    const cards = [...document.querySelectorAll("[data-team-card]")];
    const divisions = [...document.querySelectorAll(".team-division[data-league]")];
    const leagueSections = [...document.querySelectorAll("[data-league-section]")];
    const visibleCount = document.getElementById("visible-team-count");
    const noResults = document.getElementById("team-filter-empty-js");
    const serverNoResults = document.getElementById("team-filter-empty");
    if (!form || !leagueFilter || !divisionFilter || !visibleCount || cards.length === 0) return;

    // JavaScriptで空状態を管理するため、サーバー側の初期メッセージを隠します。
    if (serverNoResults) serverNoResults.hidden = true;

    // 全グループを表示件数が0件のときにも適切に隠せるよう参照を用意します。
    const unknownSection = document.querySelector(".team-unknown");

    // 選択条件と一致する球団だけを表示し、リーグ枠・地区枠の状態も更新します。
    const applyFilters = (updateUrl) => {
        const league = leagueFilter.value;
        const division = divisionFilter.value;
        let count = 0;

        cards.forEach((card) => {
            const cardLeague = card.dataset.league || card.closest(".team-division")?.dataset.league || "unknown";
            const cardDivision = card.dataset.division || card.closest(".team-division")?.dataset.division || "unknown";
            const matches = cardLeague === "unknown"
                ? league === "all" && division === "all"
                : (league === "all" || cardLeague === league)
                    && (division === "all" || cardDivision === division);
            card.hidden = !matches;
            if (matches) count += 1;

            // 絞り込み後の条件をチーム詳細画面へ引き継ぐリンクに反映します。
            const detailUrl = new URL(card.href, window.location.href);
            detailUrl.searchParams.set("from", "teams");
            detailUrl.searchParams.set("league", league);
            detailUrl.searchParams.set("division", division);
            card.href = detailUrl.href;
        });

        // 球団がなくなった地区とリーグを隠し、空の分類枠を表示しません。
        divisions.forEach((divisionSection) => {
            const hasVisibleCard = divisionSection.querySelector("[data-team-card]:not([hidden])") !== null;
            divisionSection.hidden = !hasVisibleCard;
        });
        leagueSections.forEach((leagueSection) => {
            const hasVisibleDivision = leagueSection.querySelector(".team-division:not([hidden])") !== null;
            leagueSection.hidden = !hasVisibleDivision;
        });
        if (unknownSection) {
            const hasVisibleUnknown = unknownSection.querySelector("[data-team-card]:not([hidden])") !== null;
            unknownSection.hidden = !hasVisibleUnknown || league !== "all" || division !== "all";
        }

        // 表示件数と検索結果なしの案内を更新します。
        visibleCount.textContent = String(count);
        if (noResults) noResults.hidden = count > 0;

        // URLだけを書き換え、ページ遷移やAPI通信を発生させません。
        if (updateUrl) {
            const pageUrl = new URL(window.location.href);
            pageUrl.searchParams.set("league", league);
            pageUrl.searchParams.set("division", division);
            window.history.replaceState(null, "", pageUrl);
        }
    };

    // JavaScript有効時はフォーム送信を抑止し、変更のたびに即時反映します。
    form.addEventListener("submit", (event) => {
        event.preventDefault();
        applyFilters(true);
    });
    leagueFilter.addEventListener("change", () => applyFilters(true));
    divisionFilter.addEventListener("change", () => applyFilters(true));

    // 標準の条件クリアリンクはJavaScript有効時に画面内の状態だけを初期化します。
    const clearLink = form.querySelector(".team-filter-clear");
    clearLink?.addEventListener("click", (event) => {
        event.preventDefault();
        leagueFilter.value = "all";
        divisionFilter.value = "all";
        applyFilters(true);
    });

    // 初期選択とサーバー描画のカード・URLを同期します。
    applyFilters(true);
})();
