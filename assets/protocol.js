// Протокол годинника (QC Wireless): пакети по 16 байтів, останній — контрольна сума.
(function (root) {
  'use strict';
  const SERVICE = '6e40fff0-b5a3-f393-e0a9-e50e24dcca9e';
  const TX = '6e400002-b5a3-f393-e0a9-e50e24dcca9e';
  const RX = '6e400003-b5a3-f393-e0a9-e50e24dcca9e';

  const packet = (...bytes) => {
    if (bytes.length > 15) throw new Error('Пакет задовгий');
    const p = new Uint8Array(16);
    p.set(bytes);
    p[15] = p.reduce((a, b) => a + b, 0) & 255;
    return p;
  };
  const valid = p => p.length === 16 && (p.slice(0, 15).reduce((a, b) => a + b, 0) & 255) === p[15];
  const bcd = n => ((n / 10 | 0) << 4) | (n % 10);
  const unbcd = b => (b >> 4) * 10 + (b & 15);
  const u16 = (p, i) => p[i] | p[i + 1] << 8;

  // Останній байт — мова годинника: 1 — англійська, 0 — китайська.
  const timePacket = (d, lang = 1) => packet(0x01, bcd(d.getFullYear() % 100), bcd(d.getMonth() + 1),
    bcd(d.getDate()), bcd(d.getHours()), bcd(d.getMinutes()), bcd(d.getSeconds()), lang);

  const stepsDone = p => p[1] === 0xff || (p[1] !== 0xf0 && p[5] === p[6] - 1);
  function parseSteps(packets) {
    let steps = 0, meters = 0;
    for (const p of packets) {
      if (p[1] === 0xff || p[1] === 0xf0) continue;
      steps += u16(p, 9);
      meters += u16(p, 11);
    }
    return { steps, meters };
  }

  // Годинник рахує добу за місцевим часом, поданим так, ніби це UTC.
  function heartRequest(day) {
    const t = Date.UTC(day.getFullYear(), day.getMonth(), day.getDate()) / 1000;
    return [0x15, t & 255, t >>> 8 & 255, t >>> 16 & 255, t >>> 24 & 255];
  }
  function heartDone() {
    let size = 0;
    return p => {
      if (p[1] === 0xff) return true;
      if (p[1] === 0) { size = p[2]; return size <= 1; }
      return size > 0 && p[1] === size - 1;
    };
  }
  function parseHeart(packets) {
    let range = 5;
    const out = [];
    for (const p of packets) {
      if (p[1] === 0xff) return [];
      if (p[1] === 0) { range = p[3] || 5; continue; }
      const first = p[1] === 1;
      const base = first ? 0 : 9 + (p[1] - 2) * 13;
      const values = p.slice(first ? 6 : 2, 15);
      values.forEach((bpm, i) => {
        const minute = (base + i) * range;
        if (bpm > 0 && minute < 1440) out.push({ minute, bpm });
      });
    }
    return out;
  }

  // Великі кадри: BC, код, довжина LE16, CRC-16 LE, дані.
  const FACE_LIST = 0x35, FACE_INIT = 0x36, FACE_DATA = 0x37, FACE_FINISH = 0x38, FACE_DELETE = 0x39, FACE_BLOCK = 1024;
  function crc16(data) {
    let c = 0xffff;
    for (const b of data) { c ^= b; for (let i = 0; i < 8; i++) c = c & 1 ? c >>> 1 ^ 0xa001 : c >>> 1; }
    return c;
  }
  function bulkFrame(op, data = []) {
    const c = crc16(data);
    return Uint8Array.from([0xbc, op, data.length & 255, data.length >> 8, c & 255, c >> 8, ...data]);
  }
  // Збирає кадр зі шматків; пошкоджений кадр відкидає.
  function assembler(onFrame) {
    let buf = [];
    return part => {
      if (!buf.length && part[0] !== 0xbc) return;
      buf.push(...part);
      while (buf.length >= 6) {
        const end = 6 + (buf[2] | buf[3] << 8);
        if (buf.length < end) return;
        const data = buf.slice(6, end), op = buf[1], ok = crc16(data) === (buf[4] | buf[5] << 8);
        buf = buf.slice(end);
        if (buf.length && buf[0] !== 0xbc) buf = [];
        if (ok) onFrame(op, data);
      }
    };
  }
  // Дані: кількість, далі [чи можна видалити, довжина назви, назва].
  function parseFaces(d) {
    const out = [];
    for (let i = 1; i < d.length;) {
      const len = d[i + 1];
      if (len === undefined || i + 2 + len > d.length) throw new Error('Пошкоджений список циферблатів');
      out.push({ deletable: d[i] === 1, name: new TextDecoder().decode(Uint8Array.from(d.slice(i + 2, i + 2 + len))) });
      i += 2 + len;
    }
    if (out.length !== (d[0] || 0)) throw new Error('Пошкоджений список циферблатів');
    return out;
  }
  const deleteFaceData = name => [1, ...new TextEncoder().encode(name)];

  const faceInitData = (name, size) => {
    const n = [...new TextEncoder().encode(name)];
    return [1, size & 255, size >> 8 & 255, size >> 16 & 255, size >>> 24, 0, 0, 0, 0, n.length, ...n];
  };
  // Годинник чекає блоки у форматі LZO1X; пишемо їх без стиснення, це дозволений варіант потоку.
  function lzoLiteral(raw) {
    const head = [];
    if (raw.length <= 238) head.push(raw.length + 17);
    else { let rest = raw.length - 18; head.push(0); while (rest > 255) { head.push(0); rest -= 255; } head.push(rest); }
    return [...head, ...raw, 17, 0, 0];
  }
  const faceBlockData = (index, raw) => [index & 255, index >> 8, ...lzoLiteral(raw)];
  async function installFace(client, name, file, onProgress = () => {}) {
    const total = Math.ceil(file.length / FACE_BLOCK);
    if (!total || total > 65535) throw new Error('Неправильний файл циферблата');
    const start = await client.bulk(FACE_INIT, faceInitData(name, file.length), 20000);
    if (start[0] !== 0) throw new Error(`Годинник відмовився прийняти циферблат (код ${start[0]}). Імовірно, для нього немає місця: видаліть зайвий і повторіть.`);
    for (let i = 0; i < total; i++) {
      await client.bulk(FACE_DATA, faceBlockData(i + 1, file.slice(i * FACE_BLOCK, (i + 1) * FACE_BLOCK)), 15000);
      onProgress(i + 1, total);
    }
    const end = await client.bulk(FACE_FINISH, [], 30000);
    if (end[0] !== 0) throw new Error(`Годинник не зміг зберегти циферблат (код ${end[0]}).`);
  }

  // Черга запитів: наступний іде лише після відповіді на попередній.
  class Client {
    constructor(write, log = () => {}) {
      this.write = write; this.log = log; this.tail = Promise.resolve(); this.pending = null; this.onEvent = () => {};
      this.receiveBulk = assembler((op, data) => { this.log('←', [0xbc, op, ...data]); const w = this.pending; if (w && w.op === op) w.ok(data); });
    }
    receive(p) {
      this.log('←', p);
      if (!valid(p)) return;
      const w = this.pending;
      if (w && (p[0] & 0x7f) === w.cmd) {
        if (p[0] & 0x80) return w.fail(new Error('Годинник не підтримує цю функцію'));
        w.packets.push(p);
        if (w.done(p)) w.ok(w.packets);
        return;
      }
      if (p[0] === 0x73) this.onEvent(p);
    }
    request(bytes, { done = () => true, timeout = 4000, partial = false } = {}) {
      const run = () => new Promise((resolve, reject) => {
        const p = packet(...bytes);
        const end = fn => v => { clearTimeout(timer); this.pending = null; fn(v); };
        const w = { cmd: bytes[0], packets: [], done, ok: end(resolve), fail: end(reject) };
        const timer = setTimeout(() => partial && w.packets.length ? w.ok(w.packets) : w.fail(new Error('Годинник не відповів')), timeout);
        this.pending = w;
        this.log('→', p);
        Promise.resolve(this.write(p)).catch(w.fail);
      });
      const r = this.tail.then(run);
      this.tail = r.catch(() => {});
      return r;
    }
    bulk(op, data = [], timeout = 8000) {
      const run = () => new Promise((resolve, reject) => {
        const p = bulkFrame(op, data);
        const end = fn => v => { clearTimeout(timer); this.pending = null; fn(v); };
        const w = { op, ok: end(resolve), fail: end(reject) };
        const timer = setTimeout(() => w.fail(new Error('Годинник не відповів')), timeout);
        this.pending = w;
        this.log('→', p);
        Promise.resolve(this.write(p)).catch(w.fail);
      });
      const r = this.tail.then(run);
      this.tail = r.catch(() => {});
      return r;
    }
    send(p) {
      const r = this.tail.then(() => { this.log('→', p); return this.write(p); });
      this.tail = r.catch(() => {});
      return r;
    }
    abort(err) { if (this.pending) this.pending.fail(err); }
  }

  const api = { SERVICE, TX, RX, packet, valid, unbcd, u16, timePacket, stepsDone, parseSteps, heartRequest, heartDone, parseHeart, FACE_LIST, FACE_INIT, FACE_DATA, FACE_FINISH, FACE_DELETE, lzoLiteral, installFace, bulkFrame, assembler, parseFaces, deleteFaceData, Client };
  if (typeof module !== 'undefined') module.exports = api; else root.Plum = api;
})(typeof self !== 'undefined' ? self : this);
