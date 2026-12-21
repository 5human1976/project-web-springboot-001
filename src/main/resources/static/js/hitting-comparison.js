(() => {
    const seasons = document.querySelector('#seasons');
    const form = document.querySelector('#players');
    const results = document.querySelector('#results');
    const feedback = document.querySelector('#feedback');
    const swap = document.querySelector('#swap');
    const normalize = text => text.normalize('NFKC').toLowerCase().replace(/[\s・]/g, '');
    const slots = [...form.querySelectorAll('.slot')];
    const initial = slots.map(slot => slot.querySelector('select').value);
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
    seasons.addEventListener('change', () => {
        feedback.textContent = '候補を更新してください。';
        form.querySelectorAll('button').forEach(button => button.disabled = true);
    });
    form.addEventListener('submit', event => {
        const values = new FormData(form);
        if (values.get('playerA') === values.get('playerB') && values.get('seasonA') === values.get('seasonB')) {
            event.preventDefault();
            feedback.textContent = '同じ選手を比較する場合は年度を変更してください。';
        }
    });

    const data = results && JSON.parse(results.dataset.chart);
    const charts = [];
    const colors = ['#1762a0', '#aa451a'];
    const names = {AVG:'打率', SLG:'長打率', OBP:'出塁率', HR:'本塁打率', BB:'四球率', SO:'三振回避', SB:'盗塁頻度'};
    const metric = document.querySelector('#metric');
    const value = (key, n) => n == null ? '–' : ['AVG','OPS','OBP','SLG'].includes(key) ? n.toFixed(3) : n;
    function draw(canvas, type, labels, datasets, options) {
        if (!canvas) return;
        try {
            charts.push(new Chart(canvas, {type, data:{labels, datasets},
                options:{responsive:true, maintainAspectRatio:false, animation:false, ...options}}));
        } catch {
            document.querySelector('#fallback').hidden = false;
        }
    }
    function render() {
        charts.splice(0).forEach(chart => chart.destroy());
        document.querySelector('#fallback').hidden = !!window.Chart;
        const excluded = Object.keys(names).filter(key => !data.axes.includes(key));
        document.querySelector('#excluded').textContent = excluded.length ?
            '成績または基準人数が不足している軸　' + excluded.map(key => names[key]).join('、') : '';
        if (!window.Chart) return;
        draw(document.querySelector('#radar'), 'radar', data.axes.map(key => names[key]),
            data.radar.map((points, i) => ({
                label:data.labels[i], data:points.map(p => p.score), borderColor:colors[i],
                backgroundColor:colors[i] + '22', borderDash:i ? [6,3] : []
            })), {scales:{r:{min:0,max:100,ticks:{stepSize:25}}},plugins:{tooltip:{callbacks:{
                label(ctx) {
                    const point = data.radar[ctx.datasetIndex][ctx.dataIndex];
                    return ctx.dataset.label + '　' + point.score + ' / 100（基準 ' + point.population +
                        '人）実値 ' + point.value.toFixed(3);
                }
            }}}});
        const key = metric.value;
        draw(document.querySelector('#line'), 'line', data.years, data.lines[key].map((points, i) => {
            const side = data.seriesSlots[i];
            return {label:data.labels[side].replace(/^\d+年 /, '') + ' · ' + key, data:points,
                spanGaps:false, borderColor:colors[side], backgroundColor:colors[side], borderDash:side ? [6,3] : []};
        }), {scales:{y:{beginAtZero:true}}});
        for (const row of results.querySelectorAll('.bar')) {
            const key = row.querySelector('strong').textContent;
            const values = data.bars[key];
            row.querySelector('output').textContent = values.map(n => value(key, n)).join('\n');
            draw(row.querySelector('canvas'), 'bar', ['A','B'], [{label:key, data:values, backgroundColor:colors}],
                {indexAxis:'y', scales:{x:{beginAtZero:true, ticks:{maxTicksLimit:4}}},
                    plugins:{legend:{display:false}, tooltip:{callbacks:{title:items => data.labels[items[0].dataIndex]}}}});
        }
    }
    if (results) {
        render();
        metric.addEventListener('change', render);
    }
    swap.hidden = false;
    swap.addEventListener('click', () => {
        const pair = form.querySelector('.pair');
        pair.prepend(pair.lastElementChild);
        const query = new URLSearchParams(new FormData(seasons));
        [...pair.children].forEach((slot, i) => {
            const key = i ? 'B' : 'A';
            const year = slot.querySelector('input[type=hidden]');
            const player = slot.querySelector('select');
            const label = slot.querySelector('label');
            year.name = 'season' + key;
            seasons.elements[year.name].value = year.value;
            player.id = player.name = label.htmlFor = 'player' + key;
            label.textContent = '選手 ' + key + '　' + year.value + '年';
            slot.querySelector('input[type=search]').setAttribute('aria-label', '選手' + key + 'を検索');
            query.set(year.name, year.value);
            query.set(player.name, player.value);
        });
        if (!results) return;
        initial.reverse();
        const identities = results.querySelector('.pair');
        identities.prepend(identities.lastElementChild);
        [...identities.children].forEach((card, i) => {
            const title = card.querySelector('strong');
            title.textContent = (i ? 'B' : 'A') + title.textContent.slice(1);
        });
        for (const row of results.querySelectorAll('tr')) row.append(row.children[1]);
        [...results.querySelectorAll('thead th')].slice(1).forEach((th,i) => {
            th.textContent = (i ? 'B' : 'A') + th.textContent.slice(1);
        });
        data.labels.reverse();
        data.radar.reverse();
        Object.values(data.bars).forEach(values => values.reverse());
        data.seriesSlots = data.seriesSlots.map(i => 1-i);
        query.set('playerA', initial[0]);
        query.set('playerB', initial[1]);
        // 表示中の比較結果に合わせて詳細リンクの復帰条件も交換します。
        for (const link of identities.querySelectorAll('.comparison-player')) {
            const url = new URL(link.href);
            for (const key of ['seasonA', 'seasonB', 'playerA', 'playerB']) {
                url.searchParams.set('cmp' + key[0].toUpperCase() + key.slice(1), query.get(key));
            }
            link.href = url.href;
        }
        history.replaceState(null, '', '?' + query);
        render();
    });
})();
