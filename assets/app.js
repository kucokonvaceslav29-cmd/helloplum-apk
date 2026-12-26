{
  const P = window.Plum, $ = id => document.getElementById(id);
  const fmt = n => n.toLocaleString('uk-UA');
  let client = null, heart = [], faces = [], face = 0, busy = false;

  const status = (text, err = false) => { $('status').textContent = text; $('status').classList.toggle('err', err); };
  const lines = [];
  const log = (dir, p) => {
    lines.push(`${new Date().toLocaleTimeString('uk-UA')} ${dir} ${[...p.slice(0, 40)].map(b => b.toString(16).padStart(2, '0')).join(' ')}${p.length > 40 ? ` … (${p.length} байтів)` : ''}`);
    if (lines.length > 300) lines.shift();
    $('log').textContent = lines.join('\n');
  };
  const tick = () => { $('clock').textContent = new Date().toLocaleTimeString('uk-UA', { hour: '2-digit', minute: '2-digit' }); };
  tick(); setInterval(tick, 5000);

  function setBusy(on) {
    busy = on;
    document.querySelectorAll('#panel button, #panel input').forEach(e => { e.disabled = on; });
  }
  // Кожна дія: блокує кнопки, показує результат або зрозумілу помилку.
  async function act(label, fn) {
    if (busy || !client) return;
    setBusy(true); status(label);
    try { const m = await fn(); if (client) status(m || 'Готово.'); }
    catch (e) { status(e.message, true); }
    finally { setBusy(false); }
  }

  async function readBattery() {
    const [p] = await client.request([0x03]);
    $('faceBat').textContent = `${p[1]}%${p[2] === 1 ? ' заряджається' : ''}`;
  }
  async function readToggles() {
    const [h] = await client.request([0x16, 1]); $('autoHr').checked = h[2] === 1; $('autoHr').dataset.interval = h[3];
    const [o] = await client.request([0x2c, 1]); $('autoOx').checked = o[2] === 1;
  }
  const readDay = async off => P.parseSteps(await client.request([0x43, off, 0x0f, 0, 0x5f, 1], { done: P.stepsDone, timeout: 6000 }));
  async function readSteps() {
    const days = [];
    for (let i = 0; i < 7; i++) days.push(await readDay(i));
    showToday(days[0].steps, days[0].meters);
    const max = Math.max(1, ...days.map(d => d.steps));
    $('week').replaceChildren(...days.map((d, i) => {
      const date = new Date(); date.setDate(date.getDate() - i);
      const row = document.createElement('div'), name = document.createElement('span'), cell = document.createElement('span'), bar = document.createElement('i'), val = document.createElement('span');
      name.textContent = i ? date.toLocaleDateString('uk-UA', { weekday: 'short' }) : 'сьог.';
      bar.style.cssText = `display:block;width:${d.steps / max * 100}%`; cell.append(bar);
      val.textContent = fmt(d.steps); row.append(name, cell, val); return row;
    }));
  }
  function showToday(steps, meters) {
    $('steps').textContent = fmt(steps);
    $('stepsInfo').textContent = `${(meters / 1000).toLocaleString('uk-UA', { maximumFractionDigits: 1 })} км`;
  }

  async function readHeart() {
    heart = P.parseHeart(await client.request(P.heartRequest(new Date()), { done: P.heartDone(), timeout: 7000, partial: true }));
    const v = heart.map(h => h.bpm);
    $('hrNow').textContent = v.length ? `${v.at(-1)} уд/хв` : 'Немає даних';
    $('hrInfo').textContent = v.length ? `від ${Math.min(...v)} до ${Math.max(...v)}` : 'Увімкніть автоматичний пульс, щоб накопичувати історію.';
    draw();
  }
  function draw() {
    const svg = $('chart'), w = svg.clientWidth, h = 180;
    svg.replaceChildren(); svg.style.display = heart.length ? '' : 'none';
    if (!heart.length || !w) return;
    svg.setAttribute('viewBox', `0 0 ${w} ${h}`);
    const add = (tag, attrs, text) => { const e = document.createElementNS('http://www.w3.org/2000/svg', tag); for (const k in attrs) e.setAttribute(k, attrs[k]); if (text) e.textContent = text; svg.append(e); };
    const lo = Math.floor((Math.min(...heart.map(x => x.bpm)) - 5) / 10) * 10, hi = Math.ceil((Math.max(...heart.map(x => x.bpm)) + 5) / 10) * 10;
    const x = m => 32 + m / 1440 * (w - 44), y = b => 10 + (hi - b) / (hi - lo) * (h - 40);
    for (const b of [lo, (lo + hi) / 2, hi]) { add('line', { x1: 32, x2: w - 12, y1: y(b), y2: y(b), stroke: 'var(--line)' }); add('text', { x: 0, y: y(b) + 4, fill: 'var(--soft)', 'font-size': 13 }, String(Math.round(b))); }
    for (const t of [0, 6, 12, 18, 24]) add('text', { x: x(t * 60), y: h - 6, fill: 'var(--soft)', 'font-size': 13, 'text-anchor': t === 24 ? 'end' : 'middle' }, `${t}:00`);
    let d = '', prev = -99;
    for (const p of heart) { d += `${p.minute - prev > 60 ? 'M' : 'L'}${x(p.minute).toFixed(1)} ${y(p.bpm).toFixed(1)}`; prev = p.minute; }
    add('path', { d, fill: 'none', stroke: 'var(--act)', 'stroke-width': 2.5, 'stroke-linejoin': 'round', 'stroke-linecap': 'round' });
  }
  const chartObserver = new ResizeObserver(draw); chartObserver.observe($('chart').parentElement);

  // Годинник віддає лише назви файлів, тому свої підписи зберігаємо в браузері.
  let names = {};
  try { names = JSON.parse(localStorage.getItem('faceNames')) || {}; } catch (e) { /* зіпсовані дані ігноруємо */ }
  const faceName = i => names[faces[i].name] || `Циферблат ${i + 1}`;
  async function readFaces() {
    faces = P.parseFaces(await client.bulk(P.FACE_LIST));
    const [p] = await client.request([0x75, 0]); face = p[2] - 1;
    showFaces();
  }
  function showFaces() {
    $('faceInfo').textContent = `На годиннику ${faces.length}. Натисніть на картинку або «Увімкнути», щоб перемкнути. Назву можна вписати свою.`;
    $('faces').replaceChildren(...faces.map((f, i) => {
      const li = document.createElement('li'), head = document.createElement('span'), input = document.createElement('input'), row = document.createElement('div');
      li.className = i === face ? 'on' : ''; li.title = f.name;
      head.textContent = `№ ${i + 1}`;
      if (i === face) { const b = document.createElement('b'); b.textContent = ' зараз на екрані'; head.append(b); }
      input.type = 'text'; input.id = `face${i}`; input.maxLength = 40; input.placeholder = 'Ваша назва'; input.value = names[f.name] || ''; input.setAttribute('aria-label', `Назва циферблата ${i + 1}`);
      input.onchange = () => { const v = input.value.trim(); if (v) names[f.name] = v; else delete names[f.name]; try { localStorage.setItem('faceNames', JSON.stringify(names)); status('Назву збережено.'); } catch (e) { status('Браузер не дозволив зберегти назву.', true); } };
      row.className = 'row';
      if (i !== face) {
        const use = document.createElement('button'); use.textContent = 'Увімкнути'; use.className = 'main'; use.onclick = () => pickFace(f.name); row.append(use);
        if (f.deletable) { const del = document.createElement('button'); del.textContent = 'Видалити'; del.onclick = () => askDelete(f.name); row.append(del); }
      }
      const pic = document.createElement(i === face ? 'div' : 'button'), img = document.createElement('img'), box = document.createElement('div');
      pic.className = 'pic'; img.alt = ''; img.src = `faces/${encodeURIComponent(f.name.replace(/\.[^.]*$/, ''))}.png`;
      img.onerror = () => { pic.textContent = 'Немає картинки'; };
      if (i !== face) { pic.setAttribute('aria-label', `Увімкнути циферблат ${i + 1}`); pic.onclick = () => pickFace(f.name); }
      pic.append(img); box.append(head, input, row);
      li.append(pic, box); return li;
    }));
  }
  // Номер шукаємо за назвою у свіжому списку, бо порядок на годиннику міг змінитися.
  const pickFace = name => act('Перемикаю циферблат…', async () => {
    await readFaces();
    const i = faces.findIndex(f => f.name === name);
    if (i < 0) throw new Error('Цього циферблата вже немає на годиннику.');
    await client.request([0x75, 1, i + 1]); await readFaces();
    if (faces[face]?.name !== name) throw new Error('Годинник не перемкнув циферблат.');
    return `Увімкнено: ${faceName(face)}.`;
  });
  const step = d => { if (faces.length) pickFace(faces[(face + d + faces.length) % faces.length].name); };
  $('prevFace').onclick = () => step(-1); $('nextFace').onclick = () => step(1);
  let deleting = null;
  function askDelete(name) { deleting = name; $('delName').textContent = faceName(faces.findIndex(f => f.name === name)); $('delDlg').returnValue = 'no'; $('delDlg').showModal(); }
  $('delDlg').onclose = () => {
    const name = deleting; deleting = null;
    if ($('delDlg').returnValue !== 'yes' || !name) return;
    act('Видаляю циферблат…', async () => {
      await readFaces();
      const i = faces.findIndex(f => f.name === name);
      if (i < 0) return 'Цього циферблата вже немає на годиннику.';
      if (i === face || !faces[i].deletable) throw new Error('Цей циферблат видалити не можна.');
      await client.bulk(P.FACE_DELETE, P.deleteFaceData(name)); await readFaces(); if (catalog.length) showCatalog();
      if (faces.some(f => f.name === name)) throw new Error('Годинник не видалив циферблат.');
      return 'Циферблат видалено.';
    });
  };

  // Каталог виробника: сторінка бачить лише назви, файли завантажує й перевіряє локальний сервер.
  let catalog = [], shown = 0;
  const PAGE = 24;
  async function fetchOk(url) {
    let r;
    try { r = await fetch(url); } catch (e) { throw new Error('Застосунок не запущено. Запустіть start.bat ще раз.'); }
    if (!r.ok) throw new Error(`Каталог недоступний: ${await r.text() || r.status}. Перевірте інтернет.`);
    return r;
  }
  function showCatalog() {
    const have = new Set(faces.map(f => f.name)), free = catalog.filter(n => !have.has(n));
    $('catInfo').textContent = `Доступно ще ${free.length}. Під час встановлення не закривайте сторінку й тримайте годинник поруч.`;
    $('catalog').replaceChildren(...free.slice(0, shown).map(name => {
      const li = document.createElement('li'), pic = document.createElement('div'), img = document.createElement('img'), box = document.createElement('div'), add = document.createElement('button');
      pic.className = 'pic'; img.alt = 'Циферблат із каталогу'; img.loading = 'lazy'; img.src = `faces/${name.slice(0, 16)}.png`; img.onerror = () => { pic.textContent = 'Немає картинки'; };
      add.textContent = 'Встановити'; add.className = 'main'; add.onclick = () => install(name);
      pic.append(img); box.append(add); li.append(pic, box); return li;
    }));
    $('catMore').hidden = shown >= free.length;
  }
  $('catOpen').onclick = () => act('Завантажую каталог…', async () => {
    catalog = await (await fetchOk('/catalog')).json(); shown = PAGE; showCatalog(); $('catOpen').textContent = 'Оновити каталог'; return 'Каталог відкрито.';
  });
  $('catMore').onclick = () => { shown += PAGE; showCatalog(); };
  let installing = false;
  const install = name => act('Завантажую файл циферблата…', async () => {
    const file = new Uint8Array(await (await fetchOk(`/catalog/${name}`)).arrayBuffer());
    await readFaces();
    if (faces.some(f => f.name === name)) return 'Цей циферблат уже є на годиннику.';
    const before = faces.length;
    installing = true;
    try { await P.installFace(client, name, file, (i, n) => status(`Встановлюю циферблат: ${Math.floor(i / n * 100)}%. Не від'єднуйте годинник.`)); }
    finally { installing = false; }
    await readFaces(); showCatalog();
    if (!faces.some(f => f.name === name)) throw new Error('Файл передано, але циферблат не з\'явився у списку годинника.');
    return `Циферблат додано під № ${faces.findIndex(f => f.name === name) + 1}.` + (faces.length <= before ? ' Годинник замінив ним один зі старих.' : '');
  });
  window.addEventListener('beforeunload', e => { if (installing) e.preventDefault(); });

  async function readAll() {
    const failed = [], parts = [['заряд', readBattery], ['автовимірювання', readToggles], ['кроки', readSteps], ['пульс', readHeart], ['циферблати', readFaces]];
    for (const [name, fn] of parts) {
      if (!client) throw new Error("Зв'язок із годинником втрачено.");
      try { await fn(); } catch (e) { failed.push(name); }
    }
    if (failed.length === parts.length) throw new Error('Годинник не відповідає. Підключіть його ще раз.');
    return failed.length ? `Оновлено, але не вдалося прочитати: ${failed.join(', ')}.` : `Дані оновлено о ${new Date().toLocaleTimeString('uk-UA', { hour: '2-digit', minute: '2-digit' })}.`;
  }

  async function measure(type, unit) {
    $('measure').textContent = 'Вимірюю…';
    let good = 0;
    try {
      const packets = await client.request([0x69, type, 1], {
        timeout: 40000, partial: true,
        done: p => { if (p[1] !== type) return false; if (p[2] === 1) return true; if (p[2] === 0 && p[3] > 0) { good++; $('measure').textContent = `${p[3]} ${unit}…`; } return good >= 3; }
      });
      const mine = packets.filter(p => p[1] === type), last = mine.filter(p => p[2] === 0 && p[3] > 0).at(-1);
      if (last) { $('measure').textContent = `${last[3]} ${unit}, ${new Date().toLocaleTimeString('uk-UA', { hour: '2-digit', minute: '2-digit' })}`; return 'Вимірювання завершено.'; }
      throw new Error(mine.some(p => p[2] === 1) ? 'Годинник не на руці або прилягає нещільно. Затягніть ремінець і повторіть.' : 'Не вдалося виміряти. Спробуйте ще раз.');
    } catch (e) { $('measure').textContent = ''; throw e; }
    finally { if (client) await client.send(P.packet(0x6a, type, 0, 0)).catch(() => {}); }
  }

  function onEvent(p) {
    if (p[1] === 0x12) showToday(p[2] << 16 | p[3] << 8 | p[4], p[8] << 16 | p[9] << 8 | p[10]);
    else if (p[1] === 0x0c && !busy) readBattery().catch(() => {});
  }

  async function start(write, label) {
    client = new P.Client(write, log); client.onEvent = onEvent;
    $('panel').hidden = false; $('connect').textContent = 'Від\'єднати'; $('demo').hidden = true; $('info').textContent = label;
    await act('Читаю дані з годинника…', readAll);
  }
  function stop(text, err = false) {
    if (client) client.abort(new Error("Зв'язок із годинником втрачено."));
    client = null;
    $('panel').hidden = true; $('connect').textContent = 'Підключити'; $('demo').hidden = false; $('faceBat').textContent = 'не підключено';
    $('info').textContent = 'Керування годинником C_Hello plum через Bluetooth. Дані лишаються на цьому пристрої.';
    status(text, err);
  }

  // На ПК зв'язок іде через локальний сервер і ble.exe, тому вікно вибору пристрою не потрібне.
  const STATES = { scan: "Шукаю годинник. Якщо його щойно від'єднали, це може тривати до хвилини…", connect: "Знайшов, з'єднуюся…" };
  const FAILS = {
    notfound: "Годинник не знайдено. Від'єднайте його від телефона (вимкніть там Bluetooth), увімкніть екран і повторіть.",
    connect: "Годинник видно, але з'єднатися не вдалося. Вимкніть Bluetooth на телефоні й повторіть.",
    radio: 'Bluetooth на цьому ПК вимкнено. Увімкніть його в параметрах Windows.',
    lost: "Зв'язок втрачено. Піднесіть годинник ближче й підключіть знову.",
    taken: 'Годинник підключили в іншій вкладці. Користуйтеся нею або натисніть «Підключити» тут.',
    helper: 'Не запускається ble.exe. Запустіть застосунок через start.bat.'
  };
  // У застосунку для Android зв'язок іде через вбудований модуль, на ПК — через локальний сервер.
  const native = window.PlumNative;
  if (native) {
    FAILS.notfound = "Годинник не знайдено. Відкрийте DeeFit Pro й від'єднайте його там або закрийте DeeFit Pro, увімкніть екран годинника й повторіть.";
    FAILS.connect = "Годинник видно, але з'єднатися не вдалося. Закрийте DeeFit Pro й повторіть.";
    FAILS.radio = 'Bluetooth вимкнено. Увімкніть його й повторіть.';
    FAILS.idle = 'Годинник від\'єднано, щоб берегти батарею.';
    FAILS.perm = 'Без дозволу «Пристрої поблизу» підключитися не можна. Надайте його в налаштуваннях застосунку.';
    status('Натисніть «Підключити» і дозвольте доступ до пристроїв поблизу.');
  }
  let source = null, idle = false;
  const closeSource = () => { if (source) source.close(); source = null; };
  async function bridgeWrite(p) {
    const line = (p[0] === 0xbc ? 'B' : '') + [...p].map(b => b.toString(16).padStart(2, '0')).join('');
    if (native) { if (!native.write(line)) throw new Error(FAILS.lost); return; }
    const r = await fetch('/ble/write', { method: 'POST', body: line });
    if (!r.ok) throw new Error(FAILS.lost);
  }
  function fail(code) { source = native ? null : (closeSource(), null); idle = code === 'idle'; stop(FAILS[code] || FAILS.lost, !idle); }
  const nativeSource = { close: () => native.close() };
  function onLine(line) {
    const [, kind, rest] = line.match(/^(\S+) ?(.*)$/);
    if (window.plumSettings && plumSettings.onLine(kind, rest)) return;
    // Вікно знову на екрані: повертаємо зв'язок, який розірвали заради батареї.
    if (kind === 'WAKE') { if ((idle || native.ready()) && !source && !client && native.permitted()) $('connect').click(); return; }
    // Зв'язок відновився у фоні, поки сторінка була відкрита.
    if (native && kind === 'READY' && !source && !client) source = nativeSource;
    if (!source) return;
    if (kind === 'STATE') status(STATES[rest]);
    else if (kind === 'READY') { const [name, fw] = rest.split('|'); start(bridgeWrite, name + (fw ? `, прошивка ${fw}` : '')); }
    else if (kind === 'RX') { if (client) client.receive(Uint8Array.from(rest.match(/../g), h => parseInt(h, 16))); }
    else if (kind === 'BX') { if (client) client.receiveBulk(rest.match(/../g).map(h => parseInt(h, 16))); }
    else if (kind === 'FAIL') fail(rest);
  }
  $('connect').onclick = () => {
    idle = false;
    if (client || source) { closeSource(); stop("Годинник від'єднано."); return; }
    $('connect').textContent = 'Скасувати'; $('demo').hidden = true; status(STATES.scan);
    if (native) { source = nativeSource; native.open(); return; }
    const es = source = new EventSource('/ble/events');
    es.onmessage = e => { if (source === es) onLine(e.data); };
    es.onerror = () => { if (source === es) { closeSource(); stop('Застосунок не запущено або його вікно закрито. Запустіть start.bat ще раз.', true); } };
  };
  $('demo').onclick = () => { const d = createDemo(p => client && client.receive(p), p => client && client.receiveBulk(p)); start(d.write, 'Демо-режим: усі дані вигадані, годинник не підключено.'); };

  $('refresh').onclick = () => act('Читаю дані з годинника…', readAll);
  $('find').onclick = () => act('Шукаю годинник…', async () => { await client.request([0x50, 0x55, 0xaa]); return 'Сигнал надіслано, годинник має завібрувати.'; });
  $('mHr').onclick = () => act('Вимірюю пульс…', () => measure(1, 'уд/хв'));
  $('mOx').onclick = () => act('Вимірюю кисень…', () => measure(3, '%'));
  // Перемикач показує те, що годинник справді зберіг, а не те, що натиснуто.
  const toggle = (id, name, bytes) => { $(id).onchange = e => { const on = e.target.checked; act('Зберігаю…', async () => {
    try { await client.request(bytes(on)); } finally { if (client) await readToggles(); }
    if ($(id).checked !== on) throw new Error('Годинник не зберіг зміну.');
    return `${name}: ${on ? 'увімкнено' : 'вимкнено'}.`; }); }; };
  toggle('autoHr', 'Автоматичний пульс', on => [0x16, 2, on ? 1 : 2, +$('autoHr').dataset.interval || 0]);
  toggle('autoOx', 'Автоматичний SpO₂', on => [0x2c, 2, on ? 1 : 0]);
  $('time').onclick = () => { $('timeDlg').returnValue = 'no'; $('timeDlg').showModal(); };
  $('timeDlg').onclose = () => { if ($('timeDlg').returnValue === 'yes') act('Виставляю час…', async () => { await client.request([...P.timePacket(new Date()).slice(0, 15)]); return 'Час виставлено.'; }); };
  if (native) {
    window.plumEvent = onLine; native.sync();
    if (native.ready() || (plumSettings.look.auto && native.permitted())) $('connect').click();
  }
}
