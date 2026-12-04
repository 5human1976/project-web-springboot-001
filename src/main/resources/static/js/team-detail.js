/* 表示済みロスターを検索・絞り込みし、API通信なしで件数を更新します。 */
(() => {
    const roster = document.querySelector('#roster-heading')?.parentElement;
    if (!roster) return;
    const tools = roster.querySelector('.team-roster-tools');
    const search = document.getElementById('player-search');
    const positions = document.getElementById('position-filter');
    const clear = document.getElementById('clear-roster-filters');
    const count = roster.querySelector('.team-roster-count');
    const noResults = document.getElementById('roster-no-results');
    const tableRegion = roster.querySelector('.app-table-scroll');
    if (!tools || !search || !positions || !clear || !count || !noResults || !tableRegion) return;

    // 取得済みロスターから重複しないポジション選択肢を作成します。
    const players = Array.from(tableRegion.querySelectorAll('tbody tr'), row => ({
        row,
        name: (row.dataset.playerName || '').toLowerCase(),
        position: row.dataset.position?.trim() ? row.dataset.position : '-'
    }));
    const values = [...new Set(players.map(player => player.position))].sort((a, b) => a.localeCompare(b));
    for (const value of values) {
        const option = document.createElement('option');
        option.value = value;
        option.textContent = value === '-' ? '不明' : value;
        positions.append(option);
    }
    const total = players.length;

    // 名前と完全一致するポジションを同時に適用して件数を表示します。
    const update = () => {
        const query = search.value.trim().toLowerCase();
        const position = positions.value;
        let visible = 0;
        for (const player of players) {
            const nameMatches = player.name.includes(query);
            const positionMatches = position === '' || player.position === position;
            player.row.hidden = !(nameMatches && positionMatches);
            if (!player.row.hidden) visible++;
        }
        count.textContent = `表示：${visible} / ${total}名`;
        noResults.hidden = visible !== 0;
        tableRegion.hidden = visible === 0;
    };
    search.addEventListener('input', update);
    positions.addEventListener('change', update);
    clear.addEventListener('click', () => {
        search.value = '';
        positions.value = '';
        update();
        search.focus();
    });
    tools.hidden = false;
    count.hidden = false;
})();
