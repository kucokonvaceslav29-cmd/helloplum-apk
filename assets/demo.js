// Імітація годинника для демо-режиму й тестів. Дані вигадані.
(function (root) {
  'use strict';
  const P = typeof module !== 'undefined' ? require('./protocol.js') : root.Plum;
  function createDemo(receive, receiveBulk = () => {}) {
    const st = { hr: 1, spo2: 0, worn: true, sent: [], face: 2, faces: ['demo-standard.di', 'demo-analog.de', 'demo-digital.de', 'demo-sport.de'] };
    const bulk = (op, data) => setTimeout(() => { const f = P.bulkFrame(op, data); for (let i = 0; i < f.length; i += 20) receiveBulk(f.slice(i, i + 20)); }, 15);
    const daySteps = [6240, 9120, 4380, 11050, 7630, 8210, 5470];
    const reply = (...b) => setTimeout(() => receive(P.packet(...b)), 15);
    return {
      state: st,
      async write(p) {
        st.sent.push(p);
        const [c, a, b] = p;
        if (c === 0xbc) {
          if (a === P.FACE_DELETE) { const n = new TextDecoder().decode(p.slice(7)), i = st.faces.indexOf(n); if (i > 0) { st.faces.splice(i, 1); if (i < st.face - 1) st.face--; } return bulk(a, [0]); }
          if (a === P.FACE_INIT) { st.up = { name: new TextDecoder().decode(p.slice(16)), size: p[7] | p[8] << 8 | p[9] << 16, blocks: [] }; return bulk(a, [0]); }
          if (a === P.FACE_DATA) { st.up.blocks.push(p.slice(6)); return bulk(a, [0]); }
          if (a === P.FACE_FINISH) { st.faces.push(st.up.name); return bulk(a, [0]); }
          return bulk(a, [st.faces.length, ...st.faces.flatMap((n, i) => [i ? 1 : 0, n.length, ...new TextEncoder().encode(n)])]);
        }
        if (c === 0x75) { if (a === 1) st.face = b; return reply(0x75, a, st.face); }
        if (c === 0x03) return reply(3, 76, 0);
        if (c === 0x16) { if (a === 2) st.hr = b; return reply(0x16, a, st.hr, 0); }
        if (c === 0x2c) { if (a === 2) st.spo2 = b; return reply(0x2c, a, st.spo2); }
        if (c === 0x50 || c === 0x01) return reply(c);
        if (c === 0x43) {
          const s = daySteps[a]; if (!s) return reply(0x43, 0xff);
          reply(0x43, 0xf0, 2, 1);
          [0, 1].forEach(i => { const n = i ? s - (s >> 1) : s >> 1, m = Math.round(n * .7); reply(0x43, 0x26, 0x12, 0x24, 32 + i * 16, i, 2, 0, 0, n & 255, n >> 8, m & 255, m >> 8); });
          return;
        }
        if (c === 0x15) {
          reply(0x15, 0, 24, 5);
          for (let k = 1; k < 24; k++) {
            const n = k === 1 ? 9 : 13, base = k === 1 ? 0 : 9 + (k - 2) * 13;
            const v = Array.from({ length: n }, (_, i) => { const h = (base + i) / 12; return h > 18 ? 0 : Math.round(h < 7 ? 56 + 3 * Math.sin(h * 2) : 78 + 14 * Math.sin(h * 1.7) + 5 * Math.sin(h * 9)); });
            reply(0x15, k, ...(k === 1 ? [0, 0, 0, 0] : []), ...v);
          }
          return;
        }
        if (c === 0x69) {
          if (!st.worn) return reply(0x69, a, 1);
          [0, 0, 0].forEach((_, i) => setTimeout(() => receive(P.packet(0x69, a, 0, a === 3 ? 97 + i % 2 : 71 + i)), 500 * (i + 1)));
          return;
        }
        if (c === 0x6a) return;
        reply(c | 0x80, 0xee);
      }
    };
  }
  if (typeof module !== 'undefined') module.exports = createDemo; else root.createDemo = createDemo;
})(typeof self !== 'undefined' ? self : this);
