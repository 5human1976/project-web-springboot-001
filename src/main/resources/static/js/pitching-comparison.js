(() => {
    const seasons = document.querySelector('#seasons');
    const form = document.querySelector('#players');
    const results = document.querySelector('#results');
    const feedback = document.querySelector('#feedback');
    const swap = document.querySelector('#swap');
    const normalize = text => text.normalize('NFKC').toLowerCase().replace(/[\s・]/g, '');
    const slots = [...form.querySelectorAll('.slot')];
    for (const slot of slots) {
        const input = slot.querySelector('input[type=search]');
        const select = slot.querySelector('select');
        const options = [...select.options].map(option => [option, normalize(option.text)]);
        input.hidden = false;
        input.addEventListener('input', () => {
            const query = normalize(input.value);
            select.replaceChildren(...options.filter(([option, text]) => !option.value || text.includes(query))
                .map(([option]) => option));
            select.value = '';
        });
    }
    const loading = document.querySelector('#loading');
    const changed = key => seasons.elements[key].value !== form.elements[key].value;
    seasons.addEventListener('change', () => {
        const dirty = ['seasonA', 'seasonB', 'gameType'].some(changed);
        feedback.textContent = dirty ? '候補を更新してください。' : '';
        form.querySelectorAll('button').forEach(button => button.disabled = dirty);
    });
    seasons.addEventListener('submit', () => {
        loading.textContent = '投手候補を取得しています…';
    });
    seasons.addEventListener('formdata', event => {
        // 片側だけ年度を変更したときは他方の選択を引き継ぎます。
        if (changed('gameType') || changed('seasonA') === changed('seasonB')) return;
        const keep = changed('seasonA') ? 'playerB' : 'playerA';
        event.formData.set(keep, form.elements[keep].value);
    });
    function duplicate() {
        const fields = form.elements;
        if (fields.playerA.value && fields.playerA.value === fields.playerB.value &&
                fields.seasonA.value === fields.seasonB.value) {
            feedback.textContent = '同じ投手を比較する場合は年度を変更してください。';
            return true;
        }
        feedback.textContent = '';
        return false;
    }
    form.addEventListener('submit', event => {
        if (duplicate()) event.preventDefault();
        else feedback.textContent = '成績を比較しています…';
    });
    swap.hidden = false;
    swap.addEventListener('click', () => {
        if (duplicate()) return;
        // 結果画面は履歴に交換前のフォームを残し、交換後のURLで再表示します。
        if (results) {
            const fields = new FormData(form);
            const query = new URLSearchParams(fields);
            for (const key of ['season', 'player']) {
                query.set(key + 'A', fields.get(key + 'B'));
                query.set(key + 'B', fields.get(key + 'A'));
            }
            location.assign(form.action + '?' + query);
            return;
        }
        const pair = form.querySelector('.pair');
        pair.prepend(pair.lastElementChild);
        [...pair.children].forEach((slot, i) => {
            const key = i ? 'B' : 'A';
            const year = slot.querySelector('input[type=hidden]');
            const player = slot.querySelector('select');
            const label = slot.querySelector('label');
            year.name = 'season' + key;
            seasons.elements[year.name].value = year.value;
            player.id = player.name = label.htmlFor = 'player' + key;
            label.textContent = '投手 ' + key + '　' + year.value + '年';
            slot.querySelector('input[type=search]').setAttribute('aria-label', '投手' + key + 'を検索');
        });
    });
    window.addEventListener('pageshow', () => {
        loading.textContent = '';
        feedback.textContent = '';
    });
    if (!results) return;

    const metric = document.querySelector('#metric');
    const fallback = document.querySelector('#fallback');
    const colors = ['#1762a0', '#aa451a'];
    const plot = (canvas, type, labels, datasets, options) =>
        new Chart(canvas, {type, data:{labels, datasets},
            options:{responsive:true, maintainAspectRatio:false, animation:false, ...options}});
    const states = {MISSING:'欠損', UNDEFINED:'未算出（投球回ゼロ）', NO_APPEARANCE:'未登板', FAILED:'取得失敗'};
    const roles = {STARTER:'先発主体', RELIEVER:'救援主体', UNKNOWN:'判定不能'};
    const reasons = {POSTSEASON:'ポストシーズン', BELOW_MIN:'最低投球回未到達', SMALL_POOL:'少人数', OUT_UNKNOWN:'投球回不明'};
    let data;

    function scale(key, values) {
        if (key !== 'IP') return {beginAtZero:true, ticks:{maxTicksLimit:5}};
        // 座標にはOUT/3、整数目盛りには実績を切り上げた上限を使用します。
        const max = Math.max(1, Math.ceil(Math.max(...values.filter(Number.isFinite))));
        return {min:0, max, ticks:{precision:0, stepSize:Math.ceil(max / 4),
            callback:value => Number.isInteger(value) ? value : ''}};
    }

    function radar() {
        const canvas = document.querySelector('#radar');
        if (!canvas) return;
        plot(canvas, 'radar', data.axes.map(key => key.replace('_','/')), data.radar.map(({points}, i) => {
            const label = data.labels[i];
            return {label:label.slot + ' ' + label.season + '年 ' + roles[label.role],
                data:points.map(p => p.score), borderColor:colors[i], backgroundColor:colors[i] + '22',
                pointStyle:i ? 'triangle' : 'circle', borderDash:i ? [6,3] : []};
        }), {scales:{r:{min:0, max:100, ticks:{stepSize:25}, pointLabels:{font:{size:12}}}},
            plugins:{tooltip:{callbacks:{label(ctx) {
                const p = data.radar[ctx.datasetIndex].points[ctx.dataIndex];
                return [ctx.dataset.label, p.score.toFixed(1) + '点（基準 ' + p.population + '人）',
                    '実成績 ' + p.actual, ...p.reasons.map(r => '参考 · ' + reasons[r])];
            }}}}});
    }

    function line() {
        const canvas = document.querySelector('#line');
        Chart.getChart(canvas)?.destroy();
        const key = metric.value;
        const notes = [];
        const datasets = data.lines.map((series, i) => {
            const cells = series.metrics[key];
            // 同じ投手でも選択年度ごとに点の色を変え、線は1本に保ちます。
            const slots = data.years.map(year => data.labels.findIndex(l => l.id === series.id && l.season === year));
            const gaps = [];
            cells.forEach((cell, index) => {
                const year = data.years[index];
                const slot = slots[index];
                if (slot >= 0) notes.push(data.labels[slot].slot + ' ' + year + '年　' + (states[cell.state] || cell.text));
                else if (cell.value == null) gaps.push(year + '年 ' + states[cell.state]);
            });
            const label = data.lines.length === 1 ? 'A・B' : data.labels[i].slot;
            if (gaps.length) notes.push(label + '　' + gaps.join('、'));
            return {label, data:cells.map(cell => cell.value), spanGaps:false,
                pointRadius:slots.map(slot => slot < 0 ? 3 : 6), pointHitRadius:8,
                pointStyle:slots.map(slot => (slot < 0 ? i : slot) ? 'triangle' : 'circle'),
                pointBackgroundColor:slots.map(slot => colors[slot < 0 ? i : slot]),
                borderColor:colors[i], backgroundColor:colors[i], borderDash:i ? [6,3] : []};
        });
        document.querySelector('#line-info').textContent = notes.join('\n');
        plot(canvas, 'line', data.years, datasets, {
            scales:{y:scale(key, datasets.flatMap(d => d.data))},
            plugins:{tooltip:{callbacks:{label:ctx => ctx.dataset.label + '　' +
                data.lines[ctx.datasetIndex].metrics[key][ctx.dataIndex].text}}}
        });
    }

    function bars() {
        for (const bar of data.bars) {
            const cells = [bar.a, bar.b];
            const values = cells.map(c => c.value);
            const canvas = results.querySelector('canvas[data-key="' + bar.metric + '"]');
            plot(canvas, 'bar', ['A','B'], [{data:values, backgroundColor:colors}], {
                indexAxis:'y', scales:{x:scale(bar.metric, values)},
                plugins:{legend:{display:false}, tooltip:{callbacks:{
                    label:ctx => canvas.getAttribute('aria-label') + '　' + cells[ctx.dataIndex].text
                }}}
            });
        }
    }

    function destroy() {
        if (window.Chart) results.querySelectorAll('canvas').forEach(canvas => Chart.getChart(canvas)?.destroy());
    }
    function unavailable() {
        destroy();
        fallback.hidden = false;
        metric.disabled = true;
        document.querySelector('#evaluation').open = true;
    }
    function render() {
        if (!window.Chart) return unavailable();
        try {
            data = JSON.parse(results.dataset.chart);
            fallback.hidden = true;
            radar();
            line();
            bars();
            metric.disabled = false;
        } catch {
            unavailable();
        }
    }
    metric.addEventListener('change', () => {
        try {
            line();
        } catch {
            unavailable();
        }
    });
    window.addEventListener('pagehide', destroy);
    window.addEventListener('pageshow', event => {
        if (event.persisted) render();
    });
    render();
})();
