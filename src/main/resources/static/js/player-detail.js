/* サーバーで比較済みの成績セルから、選択した項目の棒グラフを描画します。 */
(() => {
    const svgNamespace = 'http://www.w3.org/2000/svg';
    const numberFormat = new Intl.NumberFormat('ja-JP', { maximumSignificantDigits: 4 });

    function svgElement(name, attributes, text) {
        // SVG要素を作成し、APIの文字列はテキストとして設定します。
        const element = document.createElementNS(svgNamespace, name);
        for (const [key, value] of Object.entries(attributes)) {
            element.setAttribute(key, value);
        }
        if (text !== undefined) element.textContent = text;
        return element;
    }

    function draw(chart, points, metric, id) {
        // 年度ごとの間隔を確保し、長期キャリアはグラフ内で横スクロールさせます。
        const left = 58;
        const spacing = 82;
        const top = 32;
        const bottom = 206;
        const width = Math.max(320, left + spacing * points.length + 18);
        const titleId = `${id}-title`;
        const descId = `${id}-desc`;
        const svg = svgElement('svg', { width, height: 244, viewBox: `0 0 ${width} 244`,
            role: 'img', 'aria-labelledby': `${titleId} ${descId}` });
        svg.append(svgElement('title', { id: titleId }, `年度別${metric}`),
            svgElement('desc', { id: descId }, points.map(point =>
                `${point.year}年 ${point.team} ${point.label}${point.highlight ? '（ゴールド枠）' : ''}`).join('、')));

        // 0を起点に目盛りを配置し、投球回だけアウト数を3で割った値を使用します。
        const max = Math.max(...points.map(point => point.value));
        const fraction = metric === '投球回' || ['打率', 'OPS', '防御率', 'WHIP'].includes(metric);
        const stepSize = max > 0 ? max / 4 : 1;
        const magnitude = 10 ** Math.floor(Math.log10(stepSize));
        const stepUnit = [1, 2, 2.5, 5, 10].find(unit => unit * magnitude >= stepSize) ?? 10;
        const step = Math.max(fraction ? 0 : 1, stepUnit * magnitude);
        const upper = Math.ceil((max || 1) / step) * step;
        const ticks = Math.round(upper / step);
        for (let tick = 0; tick <= ticks; tick++) {
            const value = tick * step;
            const y = bottom - (bottom - top) * (value / upper);
            svg.append(
                svgElement('line', { x1: left, y1: y, x2: width - 12, y2: y,
                    class: tick === 0 ? 'player-chart-axis' : 'player-chart-gridline' }),
                svgElement('text', { x: left - 7, y: y + 4, 'text-anchor': 'end', 'font-size': 12 },
                    numberFormat.format(value)));
        }

        // 球団色の棒と元の成績表記を表示し、値が0のときは短い線を描きます。
        const groupStart = (width - left - spacing * points.length) / 2 + left;
        points.forEach((point, index) => {
            const x = groupStart + spacing * (index + 0.5);
            const height = (bottom - top) * point.value / upper;
            const y = bottom - height;
            const className = point.highlight ? 'player-chart-extreme' : '';
            if (point.value === 0) {
                const zero = svgElement('line', { x1: x - 14, y1: bottom, x2: x + 14, y2: bottom,
                    stroke: point.color, 'stroke-width': 2 });
                if (point.highlight) {
                    svg.append(svgElement('rect', { x: x - 16, y: bottom - 2, width: 32,
                        height: 4, fill: 'none', class: className }));
                }
                svg.append(zero);
            } else {
                svg.append(svgElement('rect', { x: x - 17, y, width: 34, height,
                    fill: point.color, class: className }));
            }
            svg.append(
                svgElement('text', { x, y: y - 9, 'text-anchor': 'middle', 'font-size': 12 }, point.label),
                svgElement('text', { x, y: bottom + 22, 'text-anchor': 'middle', 'font-size': 12 }, point.year));
        });
        chart.replaceChildren(svg);
    }

    for (const panel of document.querySelectorAll('.player-stats-grid')) {
        // 打撃と投手の操作を独立させ、描画できた操作部だけを表示します。
        const controls = panel.querySelector('.player-chart');
        const select = controls.querySelector('select');
        const chart = controls.querySelector('.player-chart-scroll');
        const legend = controls.querySelector('.player-chart-legend');
        const highlightNote = controls.querySelector('.player-chart-highlight-note');
        const empty = controls.querySelector('.player-chart-empty');
        const rows = Array.from(panel.querySelectorAll('tbody tr'));

        function update() {
            // 作図用属性のない成績は欠損や比較対象外なので棒を作成しません。
            const metric = select.selectedOptions[0].textContent;
            const points = [];
            for (const row of rows) {
                const cell = row.cells[Number(select.value) + 2];
                if (!cell.hasAttribute('data-chart-value')) continue;
                const value = Number(cell.dataset.chartValue);
                if (!Number.isFinite(value) || value < 0) continue;
                const styles = getComputedStyle(row);
                points.push({
                    year: row.cells[0].textContent,
                    team: row.cells[1].textContent === '-' ? '所属不明' : row.cells[1].textContent,
                    label: cell.textContent,
                    value: metric === '投球回' ? value / 3 : value,
                    color: styles.getPropertyValue('--player-bar-color').trim(),
                    highlight: cell.classList.contains('player-stat-highlight')
                });
            }

            // 現在の項目に表示した球団を凡例に載せます。
            chart.replaceChildren();
            legend.replaceChildren();
            empty.hidden = points.length !== 0;
            chart.hidden = points.length === 0;
            highlightNote.hidden = points.length === 0;
            if (points.length === 0) return;
            draw(chart, points, metric, select.id);
            for (const [team, color] of new Map(points.map(point => [point.team, point.color]))) {
                const item = document.createElement('li');
                const swatch = document.createElement('span');
                swatch.className = 'player-chart-swatch';
                swatch.style.backgroundColor = color;
                swatch.setAttribute('aria-hidden', 'true');
                item.append(swatch, team);
                legend.append(item);
            }
            highlightNote.textContent = 'ゴールド枠は項目別最大値または最小値を示します。';
        }

        update();
        select.addEventListener('change', update);
        controls.hidden = false;
    }
})();
