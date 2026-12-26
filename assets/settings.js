// Вкладки, вигляд застосунку та сповіщення месенджерів. Вигляд зберігається тут, сповіщення — в Android.
{
  const $ = id => document.getElementById(id), root = document.documentElement, native = window.PlumNative;
  const CARDS = { data: 'Кроки й пульс', measure: 'Вимірювання', watch: 'Дії з годинником', faces: 'Циферблати', catalog: 'Каталог циферблатів', log: 'Журнал обміну' };
  const DEFAULTS = { theme: 'dark', hue: 340, size: 16, title: '', order: Object.keys(CARDS), hidden: [], auto: true, awake: true };
  const look = { ...DEFAULTS };
  try {
    const s = JSON.parse(localStorage.getItem('look')) || {};
    for (const k in DEFAULTS) if (typeof s[k] === typeof DEFAULTS[k]) look[k] = s[k];
    look.order = [...new Set([...look.order.filter(c => CARDS[c]), ...DEFAULTS.order])];
  } catch (e) { /* зіпсовані дані ігноруємо */ }

  const tabs = [...document.querySelectorAll('[data-tab]')];
  tabs.forEach(t => { t.onclick = () => {
    tabs.forEach(x => { x.setAttribute('aria-selected', x === t); $(x.dataset.tab).hidden = x !== t; });
    const top = document.querySelector('nav').offsetTop; if (scrollY > top) scrollTo(0, top);
  }; });

  function pick(id, options, get, set) {
    $(id).replaceChildren(...options.map(([v, label]) => { const b = document.createElement('button'); b.textContent = label; b.onclick = () => { set(v); mark(); }; return b; }));
    const mark = () => [...$(id).children].forEach((b, i) => b.setAttribute('aria-pressed', options[i][0] === get()));
    mark(); return mark;
  }

  // --- Вигляд
  const media = matchMedia('(prefers-color-scheme: dark)');
  let night = native ? native.night() : media.matches;
  const rgb = v => {
    const c = document.createElement('canvas'); c.width = c.height = 1;
    const x = c.getContext('2d'); x.fillStyle = v; x.fillRect(0, 0, 1, 1);
    return '#' + [...x.getImageData(0, 0, 1, 1).data].slice(0, 3).map(b => b.toString(16).padStart(2, '0')).join('');
  };
  function apply() {
    const dark = look.theme === 'auto' ? night : look.theme !== 'light';
    root.style.colorScheme = dark ? 'dark' : 'light';
    root.classList.toggle('black', look.theme === 'black');
    root.style.setProperty('--h', look.hue); root.style.fontSize = `${look.size}px`;
    document.querySelector('h1').textContent = look.title || 'Hello Plum';
    const panel = $('panel');
    look.order.forEach(c => { const s = document.querySelector(`[data-card=${c}]`); s.hidden = look.hidden.includes(c); panel.append(s); });
    if (native) native.look(rgb(getComputedStyle(document.querySelector('header')).backgroundColor), rgb(getComputedStyle(document.body).backgroundColor), !dark, look.awake);
  }
  const save = () => { try { localStorage.setItem('look', JSON.stringify(look)); } catch (e) { /* діятиме до закриття */ } apply(); };
  function showOrder() {
    $('order').replaceChildren(...look.order.map((c, i) => {
      const li = document.createElement('li'), label = document.createElement('label'), box = document.createElement('input');
      box.type = 'checkbox'; box.checked = !look.hidden.includes(c);
      box.onchange = () => { look.hidden = look.hidden.filter(x => x !== c); if (!box.checked) look.hidden.push(c); save(); };
      label.append(box, CARDS[c]); li.append(label);
      for (const [d, sign, name] of [[-1, '↑', 'вище'], [1, '↓', 'нижче']]) {
        const b = document.createElement('button'); b.textContent = sign; b.setAttribute('aria-label', `${CARDS[c]}: ${name}`); b.disabled = !look.order[i + d];
        b.onclick = () => { [look.order[i], look.order[i + d]] = [look.order[i + d], look.order[i]]; save(); showOrder(); }; li.append(b);
      }
      return li;
    }));
  }
  function showLook() {
    pick('theme', [['auto', 'Як у системі'], ['light', 'Світла'], ['dark', 'Темна'], ['black', 'Чорна']], () => look.theme, v => { look.theme = v; save(); });
    pick('size', [[14, 'Менший'], [16, 'Звичайний'], [18, 'Більший'], [21, 'Великий']], () => look.size, v => { look.size = v; save(); });
    const mark = pick('hues', [[340, 'Слива'], [15, 'Червоний'], [55, 'Помаранчевий'], [145, 'Зелений'], [195, 'Бірюзовий'], [250, 'Синій'], [295, 'Фіолетовий']], () => look.hue, v => { look.hue = v; $('hue').value = v; save(); });
    [...$('hues').children].forEach((b, i) => { b.setAttribute('aria-label', b.textContent); b.textContent = ''; b.style.setProperty('--c', [340, 15, 55, 145, 195, 250, 295][i]); });
    $('hue').value = look.hue; $('hue').oninput = () => { look.hue = +$('hue').value; save(); mark(); };
    $('title').value = look.title; $('title').oninput = () => { look.title = $('title').value.trim(); save(); };
    for (const k of ['auto', 'awake']) { $(k).checked = look[k]; $(k).onchange = () => { look[k] = $(k).checked; save(); }; }
    showOrder();
  }
  $('lookReset').onclick = () => { Object.assign(look, DEFAULTS, { order: [...DEFAULTS.order], hidden: [] }); save(); showLook(); };
  if (!native) media.onchange = () => { night = media.matches; apply(); };
  apply(); showLook();

  // --- Сповіщення
  const FLAGS = ['enabled', 'senderOnly', 'latin', 'icons', 'screenOff', 'dnd', 'quiet', 'economy', 'sound'];
  const RESULTS = {
    sent: 'Передано на годинник', waiting: 'Чекає, поки годинник підключиться', disabled: 'Не передано: вимкнено «Надсилати на годинник»',
    paused: 'Не передано: ви натиснули «Від\'єднати»', off: 'Не передано: цей месенджер вимкнено нижче', screen: 'Не передано: екран телефона ввімкнено',
    dnd: 'Не передано: режим «Не турбувати»', quiet: 'Не передано: тихі години', expired: 'Не передано: годинник не знайдено поруч', closed: 'Не передано: ви натиснули «Від\'єднати»', empty: 'Не передано: сповіщення без тексту', unknown: 'Не передано: цього застосунку немає в списку'
  };
  let prefs = null, asked = false, listening = false;
  function showListening() {
    $('listenInfo').textContent = !native.access() ? 'Спершу надайте доступ до сповіщень.' : !listening ? 'Android ще не запустив службу сповіщень. Зачекайте кілька секунд; якщо не допоможе, вимкніть і знову ввімкніть доступ.'
      : !prefs.enabled ? 'Служба працює, але «Надсилати на годинник» вимкнено.' : 'Служба працює. Тут видно, що надійшло від месенджерів. Тексти не зберігаються.';
  }
  function showJournal(rows) {
    $('journal').replaceChildren(...rows.map(r => {
      const [time, app, result] = r.split('|'), li = document.createElement('li'), small = document.createElement('small');
      small.textContent = RESULTS[result] || `Помилка: ${result}`; li.append(`${time} ${app}`, small); return li;
    }));
  }
  const info = t => { $('pushInfo').textContent = t; };
  function savePrefs() { if (!native.savePrefs(JSON.stringify(prefs))) info('Не вдалося зберегти налаштування.'); showListening(); }
  function showAccess(ok) {
    // Доступ просили саме заради пересилання, тож після згоди вмикаємо його одразу.
    if (ok && asked && !prefs.enabled) { prefs.enabled = true; savePrefs(); }
    if (ok) asked = false;
    showListening();
    $('accessBox').hidden = ok; $('enabled').disabled = !ok; $('enabled').checked = ok && prefs.enabled; $('pushTest').disabled = !ok;
  }
  if (native) {
    prefs = JSON.parse(native.prefs());
    for (const k of FLAGS) { $(k).checked = prefs[k]; $(k).onchange = () => { prefs[k] = $(k).checked; $('quietRow').hidden = !prefs.quiet; $('soundRow').hidden = !prefs.sound; savePrefs(); }; }
    $('quietRow').hidden = !prefs.quiet; $('soundRow').hidden = !prefs.sound;
    $('soundName').textContent = native.soundName(); $('pickSound').onclick = () => native.pickSound();
    const hhmm = m => `${String(m / 60 | 0).padStart(2, '0')}:${String(m % 60).padStart(2, '0')}`;
    for (const k of ['quietFrom', 'quietTo']) { $(k).value = hhmm(prefs[k]); $(k).onchange = () => { const [h, m] = $(k).value.split(':'); if (m === undefined) { $(k).value = hhmm(prefs[k]); return; } prefs[k] = h * 60 + +m; savePrefs(); }; }
    pick('pages', [[1, '1'], [2, '2'], [3, '3'], [4, '4']], () => prefs.pages, v => { prefs.pages = v; savePrefs(); });
    const apps = JSON.parse(native.messengers());
    if (!apps.length) $('apps').textContent = 'Відомих месенджерів на телефоні не знайдено.';
    $('apps').append(...apps.map(a => {
      const l = document.createElement('label'), box = document.createElement('input'); l.className = 'sw';
      box.type = 'checkbox'; box.checked = !prefs.off.includes(a.id);
      box.onchange = () => { prefs.off = prefs.off.filter(x => x !== a.id); if (!box.checked) prefs.off.push(a.id); savePrefs(); };
      l.append(a.name, box); return l;
    }));
    $('askAccess').onclick = () => { asked = true; native.askAccess(); }; $('appInfo').onclick = () => native.appInfo();
    $('pushTest').onclick = () => native.test();
    showAccess(native.access());
  } else { $('pushBody').hidden = true; $('pushNone').hidden = false; }

  window.plumSettings = {
    look,
    // Повертає true, якщо подія стосується налаштувань, а не зв'язку з годинником.
    onLine(kind, rest) {
      if (kind === 'NIGHT') { night = rest === 'true'; apply(); }
      else if (kind === 'ACCESS') showAccess(rest === 'true');
      else if (kind === 'LISTEN') { listening = rest === 'true'; showListening(); }
      else if (kind === 'JOURNAL') showJournal(JSON.parse(rest));
      else if (kind === 'SOUND') $('soundName').textContent = rest;
      else if (kind === 'TEST') info(rest === 'true' ? 'Надіслано. Гляньте на годинник.' : 'Спершу підключіть годинник.');
      else return false;
      return true;
    }
  };
}
