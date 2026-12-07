/*
 * Rustine de compatibilité : ajoute les fonctions JavaScript récentes que la WebView 109 (Chromium 109)
 * ne connaît pas encore et que grok.com utilise. Exécutée AVANT les scripts du site.
 * Chaque fonction n'est ajoutée que si elle est absente (def ne remplace jamais l'existant).
 */
(() => {
  'use strict';
  const def = (obj, name, fn) => {
    if (obj && typeof obj[name] === 'undefined') {
      Object.defineProperty(obj, name, { value: fn, writable: true, configurable: true });
    }
  };
  const checkCmp = (cmp) => {
    if (cmp !== undefined && typeof cmp !== 'function') {
      throw new TypeError('The comparison function must be either a function or undefined');
    }
  };

  // --- Array (Chromium 110) ---
  def(Array.prototype, 'toSorted', function (cmp) { checkCmp(cmp); return Array.from(this).sort(cmp); });
  def(Array.prototype, 'toReversed', function () { return Array.from(this).reverse(); });
  def(Array.prototype, 'toSpliced', function (start, deleteCount, ...items) {
    const a = Array.from(this);
    if (arguments.length === 0) return a;
    if (arguments.length === 1) a.splice(start); else a.splice(start, deleteCount, ...items);
    return a;
  });
  def(Array.prototype, 'with', function (index, value) {
    const a = Array.from(this);
    const i = Math.trunc(Number(index)) || 0;
    const k = i < 0 ? a.length + i : i;
    if (k < 0 || k >= a.length) throw new RangeError('Invalid index : ' + index);
    a[k] = value;
    return a;
  });
  for (const name of ['Int8Array', 'Uint8Array', 'Uint8ClampedArray', 'Int16Array', 'Uint16Array',
    'Int32Array', 'Uint32Array', 'Float32Array', 'Float64Array']) {
    const proto = globalThis[name] && globalThis[name].prototype;
    if (!proto) continue;
    def(proto, 'toSorted', function (cmp) { checkCmp(cmp); return new this.constructor(this).sort(cmp); });
    def(proto, 'toReversed', function () { return new this.constructor(this).reverse(); });
  }

  // --- Object.groupBy / Map.groupBy (Chromium 117) ---
  def(Object, 'groupBy', function (items, cb) {
    const out = Object.create(null);
    let i = 0;
    for (const x of items) {
      const key = cb(x, i++);
      const pk = typeof key === 'symbol' ? key : String(key);
      (out[pk] || (out[pk] = [])).push(x);
    }
    return out;
  });
  def(Map, 'groupBy', function (items, cb) {
    const m = new Map();
    let i = 0;
    for (const x of items) {
      const key = cb(x, i++);
      const arr = m.get(key);
      if (arr) arr.push(x); else m.set(key, [x]);
    }
    return m;
  });

  // --- Promise.withResolvers (119), Array.fromAsync (121) ---
  def(Promise, 'withResolvers', function () {
    let resolve, reject;
    const promise = new this((res, rej) => { resolve = res; reject = rej; });
    return { promise, resolve, reject };
  });
  def(Array, 'fromAsync', async function (src, mapFn, thisArg) {
    const out = [];
    let i = 0;
    if (src && src[Symbol.asyncIterator]) {
      for await (const x of src) out.push(mapFn ? await mapFn.call(thisArg, x, i++) : x);
    } else {
      for (const item of Array.from(src)) {
        const v = await item;
        out.push(mapFn ? await mapFn.call(thisArg, v, i++) : v);
      }
    }
    return out;
  });

  // --- String (111) et URL (120) ---
  const lone = /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/;
  const loneG = new RegExp(lone.source, 'g');
  def(String.prototype, 'isWellFormed', function () { return !lone.test(String(this)); });
  def(String.prototype, 'toWellFormed', function () { return String(this).replace(loneG, '�'); });
  def(URL, 'canParse', function (u, base) { try { new URL(u, base); return true; } catch (e) { return false; } });

  // --- Méthodes ensemblistes de Set (122) ---
  const asSet = (o) => new Set(o && typeof o.keys === 'function' ? o.keys() : o);
  def(Set.prototype, 'union', function (o) { const r = new Set(this); for (const x of asSet(o)) r.add(x); return r; });
  def(Set.prototype, 'intersection', function (o) {
    const s = asSet(o), r = new Set();
    for (const x of this) if (s.has(x)) r.add(x);
    return r;
  });
  def(Set.prototype, 'difference', function (o) {
    const s = asSet(o), r = new Set();
    for (const x of this) if (!s.has(x)) r.add(x);
    return r;
  });
  def(Set.prototype, 'symmetricDifference', function (o) {
    const s = asSet(o), r = new Set(this);
    for (const x of s) { if (this.has(x)) r.delete(x); else r.add(x); }
    return r;
  });
  def(Set.prototype, 'isSubsetOf', function (o) { const s = asSet(o); for (const x of this) if (!s.has(x)) return false; return true; });
  def(Set.prototype, 'isSupersetOf', function (o) { for (const x of asSet(o)) if (!this.has(x)) return false; return true; });
  def(Set.prototype, 'isDisjointFrom', function (o) { const s = asSet(o); for (const x of this) if (s.has(x)) return false; return true; });

  // --- AbortSignal.any (116) ---
  if (typeof AbortSignal !== 'undefined') {
    def(AbortSignal, 'any', function (signals) {
      const c = new AbortController();
      for (const s of signals) {
        if (s.aborted) { c.abort(s.reason); return c.signal; }
        s.addEventListener('abort', () => c.abort(s.reason), { once: true });
      }
      return c.signal;
    });
  }
})();
