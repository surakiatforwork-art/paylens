import { normalizePromptPay } from './qr.js';

const SETTINGS_KEY = 'paylens-settings';
const PAYMENTS_KEY = 'paylens-payments';
const MAX_PAYMENTS = 100;

async function sha256Hex(text) {
  const bytes = new TextEncoder().encode(text);
  const digest = await globalThis.crypto.subtle.digest('SHA-256', bytes);
  return Array.from(new Uint8Array(digest), b => b.toString(16).padStart(2, '0')).join('');
}

function readJson(storage, key, fallback) {
  try {
    const raw = storage.getItem(key);
    return raw ? JSON.parse(raw) : fallback;
  } catch {
    return fallback;
  }
}

function publicPayment(p) {
  return {
    id: p.id,
    amount: p.amount,
    created: p.created,
    status: p.status,
    demo: !!p.demo,
    paid: p.paid ?? null
  };
}

export function createStore(storage) {
  function getConfig() {
    const saved = readJson(storage, SETTINGS_KEY, null);
    if (!saved || saved.type === 'bank') return null;
    try {
      return { proxy: normalizePromptPay(saved.proxy) };
    } catch {
      return null;
    }
  }

  function saveConfig(input) {
    const config = { proxy: normalizePromptPay(input?.proxy) };
    storage.setItem(SETTINGS_KEY, JSON.stringify(config));
    return config;
  }

  function loadAll() {
    const list = readJson(storage, PAYMENTS_KEY, []);
    return Array.isArray(list) ? list : [];
  }

  function saveAll(list) {
    storage.setItem(PAYMENTS_KEY, JSON.stringify(list.slice(0, MAX_PAYMENTS)));
  }

  function listPayments() {
    return loadAll().map(publicPayment);
  }

  function createPayment(amount, demo = false) {
    if (!Number.isSafeInteger(amount) || amount < 1 || amount > 99999999) {
      throw Error('ยอดเงินไม่ถูกต้อง');
    }
    const config = getConfig();
    if (!demo && !config) {
      throw Error('กรุณาตั้งค่าบัญชีก่อนรับเงินจริง');
    }
    const payment = {
      id: globalThis.crypto.randomUUID(),
      amount,
      created: Date.now(),
      status: 'pending',
      demo: Boolean(demo),
      config,
      ref: null,
      paid: null
    };
    const list = loadAll();
    list.unshift(payment);
    saveAll(list);
    return { ...publicPayment(payment), config };
  }

  function findIndex(list, id) {
    const idx = list.findIndex(p => p.id === id);
    if (idx === -1) throw Error('ไม่พบรายการ');
    return idx;
  }

  function simulatePayment(id) {
    const list = loadAll();
    const p = list[findIndex(list, id)];
    if (p.status !== 'pending') throw Error('รายการนี้ปิดแล้ว');
    if (!p.demo) throw Error('ใช้ได้เฉพาะรายการทดลอง');
    p.status = 'paid';
    p.paid = Date.now();
    saveAll(list);
    return publicPayment(p);
  }

  async function scanSlip(id, rawPayload) {
    const list = loadAll();
    const p = list[findIndex(list, id)];
    if (p.status !== 'pending') throw Error('รายการนี้ปิดแล้ว');
    if (p.demo) throw Error('กรุณาใช้ปุ่มจำลองในโหมดทดลอง');
    const payload = String(rawPayload || '').trim();
    if (
      payload.length < 8 ||
      payload.length > 128 ||
      payload.startsWith('000201') ||
      payload.startsWith('PAYLENS-DEMO:')
    ) {
      throw Error('กรุณาสแกน QR บนสลิปโอนเงิน');
    }
    const ref = 'scan:' + (await sha256Hex(payload));
    if (list.some(item => item.id !== id && item.ref === ref)) {
      throw Error('QR นี้ถูกใช้กับรายการอื่นแล้ว');
    }
    p.status = 'paid';
    p.ref = ref;
    p.paid = Date.now();
    saveAll(list);
    return publicPayment(p);
  }

  function confirmPayment(id, received) {
    const list = loadAll();
    const p = list[findIndex(list, id)];
    if (p.status !== 'review') throw Error('กรุณาสแกนสลิปก่อนยืนยัน');
    if (received !== true) throw Error('กรุณาตรวจสอบยอดเข้าบัญชีก่อน');
    p.status = 'paid';
    p.paid = Date.now();
    saveAll(list);
    return publicPayment(p);
  }

  function rescanPayment(id) {
    const list = loadAll();
    const p = list[findIndex(list, id)];
    if (p.status !== 'review') throw Error('รายการนี้ไม่อยู่ระหว่างตรวจสอบ');
    p.status = 'pending';
    p.ref = null;
    saveAll(list);
    return publicPayment(p);
  }

  function cancelPayment(id) {
    const list = loadAll();
    const p = list[findIndex(list, id)];
    if (!['pending', 'review'].includes(p.status)) throw Error('รายการนี้ปิดแล้ว');
    p.status = 'cancelled';
    p.ref = null;
    saveAll(list);
    return { ok: true };
  }

  function clearHistory() {
    storage.removeItem(PAYMENTS_KEY);
  }

  return {
    getConfig,
    saveConfig,
    listPayments,
    createPayment,
    simulatePayment,
    scanSlip,
    confirmPayment,
    rescanPayment,
    cancelPayment,
    clearHistory
  };
}
