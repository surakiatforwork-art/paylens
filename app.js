import { makeQR } from './qr.js';
import { createStore } from './store.js';

const paths = {
  lens: '<path d="M4 8V5a1 1 0 0 1 1-1h3m8 0h3a1 1 0 0 1 1 1v3m0 8v3a1 1 0 0 1-1 1h-3m-8 0H5a1 1 0 0 1-1-1v-3"/><circle cx="12" cy="12" r="4"/>',
  scan: '<path d="M4 8V5a1 1 0 0 1 1-1h3m8 0h3a1 1 0 0 1 1 1v3m0 8v3a1 1 0 0 1-1 1h-3m-8 0H5a1 1 0 0 1-1-1v-3M3 12h18"/>',
  qr: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><path d="M14 14h3v3h4v4h-4m-3-3v3m7-8v3"/>',
  history: '<path d="M3 12a9 9 0 1 0 3-6L3 9m0-5v5h5m4-3v6l4 3"/>',
  settings: '<path d="M4 7h16M4 17h16"/><circle cx="9" cy="7" r="2.5" fill="white"/><circle cx="15" cy="17" r="2.5" fill="white"/>',
  shield: '<path d="M12 22s8-4 8-11V5l-8-3-8 3v6c0 7 8 11 8 11z"/><path d="m8 12 3 3 5-6"/>',
  grid: '<rect x="3" y="3" width="7" height="7" rx="2"/><rect x="14" y="3" width="7" height="7" rx="2"/><rect x="3" y="14" width="7" height="7" rx="2"/><rect x="14" y="14" width="7" height="7" rx="2"/>',
  calculator: '<rect x="5" y="2" width="14" height="20" rx="3"/><path d="M8 6h8M8 11h2m4 0h2m-8 4h2m4 0h2m-8 4h2m4 0h2"/>',
  arrow: '<path d="M4 12h15m-6-6 6 6-6 6"/>',
  camera: '<path d="M4 7h4l2-3h4l2 3h4a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V9a2 2 0 0 1 2-2z"/><circle cx="12" cy="14" r="4"/>',
  check: '<path d="m4 12 5 5L20 6"/>'
};

function icon(name) {
  return '<svg class="icon" viewBox="0 0 24 24" aria-hidden="true">' + (paths[name] || '') + '</svg>';
}

document.querySelectorAll('[data-icon]').forEach(el => {
  el.innerHTML = icon(el.dataset.icon);
});

const $ = id => document.getElementById(id);
const fmt = n => (n / 100).toLocaleString('th-TH', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const store = createStore(localStorage);

$('date').textContent = new Intl.DateTimeFormat('th-TH', {
  day: 'numeric',
  month: 'short',
  year: 'numeric',
  timeZone: 'Asia/Bangkok'
}).format(new Date());

let config = store.getConfig();
let demo = localStorage.getItem('paylens-demo') !== 'false';
let digits = '';
let current = null;
let stream = null;
let raf = 0;
let busy = false;
let generation = 0;
let lastPayload = '';
let toastTimer;

function toast(msg) {
  $('toast').textContent = msg;
  $('toast').hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { $('toast').hidden = true; }, 4000);
}

function updateMode() {
  $('mode').innerHTML = '<i></i> ' + (demo ? 'โหมดทดลอง' : config ? 'พร้อมรับเงินจริง' : 'ยังไม่พร้อมรับเงินจริง');
  $('noticeText').textContent = demo
    ? 'กำลังใช้งานโหมดทดลอง ยังไม่มีการรับเงินจริง'
    : 'สแกนสลิปแล้วตรวจยอดเข้าบัญชีในแอปธนาคารก่อนยืนยัน';
  $('demoToggle').checked = demo;
}

const labels = { pay: 'รับชำระเงิน', history: 'รายการทั้งหมด', settings: 'ตั้งค่าบัญชี' };
function page(id) {
  document.querySelectorAll('.page').forEach(el => { el.hidden = el.id !== id; });
  document.querySelectorAll('.navitem').forEach(el => { el.classList.toggle('active', el.dataset.page === id); });
  $('crumb').textContent = labels[id];
  if (id === 'history' || id === 'pay') loadHistory();
}

document.querySelectorAll('[data-page]').forEach(el => {
  el.addEventListener('click', () => page(el.dataset.page));
});

function amount() {
  return Math.round(Number(digits || 0) * 100);
}

function showAmount() {
  $('amount').textContent = fmt(amount());
}

function key(k) {
  if (k === 'clear') digits = '';
  else if (k === 'back') digits = digits.slice(0, -1);
  else if (k === '.') {
    if (!digits.includes('.')) digits = (digits || '0') + '.';
  } else if (/^\d$/.test(k)) {
    if (digits.includes('.') && digits.split('.')[1].length >= 2) return;
    const next = (digits === '0' ? '' : digits) + k;
    if (Number(next) > 999999.99 || next.length > 9) return;
    digits = next;
  }
  showAmount();
}

$('keypad').addEventListener('click', e => {
  const b = e.target.closest('[data-key]');
  if (b) key(b.dataset.key);
});

document.addEventListener('keydown', e => {
  if (!$('paymentModal').hidden || $('pay').hidden || /INPUT|TEXTAREA|SELECT/.test(document.activeElement.tagName)) return;
  if (/^\d$|^\.$/.test(e.key)) { e.preventDefault(); key(e.key); }
  if (e.key === 'Backspace') { e.preventDefault(); key('back'); }
  if (e.key === 'Enter' && document.activeElement.tagName !== 'BUTTON') { e.preventDefault(); createPayment(); }
  if (e.key === 'Delete') key('clear');
});

function loadHistory() {
  const payments = store.listPayments();
  const stateLabels = { paid: 'สำเร็จ', pending: 'รอชำระ', review: 'รอตรวจยอด', cancelled: 'ยกเลิก' };
  for (const [id, items] of [['recent', payments.slice(0, 4)], ['all', payments]]) {
    const el = $(id);
    el.replaceChildren();
    if (!items.length) {
      const div = document.createElement('div');
      div.className = 'empty';
      div.innerHTML = '<span>' + icon('history') + '</span> ยังไม่มีรายการรับชำระ';
      el.append(div);
      continue;
    }
    for (const p of items) {
      const row = document.createElement('div');
      row.className = 'record';
      const ico = document.createElement('span');
      ico.className = 'recicon';
      ico.innerHTML = icon(p.status === 'paid' ? 'check' : 'qr');
      const info = document.createElement('div');
      const title = document.createElement('strong');
      const sub = document.createElement('small');
      title.textContent = fmt(p.amount) + ' บาท';
      sub.textContent = new Intl.DateTimeFormat('th-TH', {
        dateStyle: 'short',
        timeStyle: 'short',
        timeZone: 'Asia/Bangkok'
      }).format(p.created) + (p.demo ? ' · ทดลอง' : '');
      info.append(title, sub);
      const state = document.createElement('span');
      state.className = 'state ' + p.status;
      state.textContent = stateLabels[p.status] || p.status;
      row.append(ico, info, state);
      el.append(row);
    }
  }
}

function fillSettings() {
  $('settingsForm').elements.proxy.value = config?.proxy || '';
  updateMode();
}

$('settingsForm').addEventListener('submit', e => {
  e.preventDefault();
  const f = Object.fromEntries(new FormData(e.target));
  try {
    config = store.saveConfig(f);
    demo = $('demoToggle').checked;
    localStorage.setItem('paylens-demo', String(demo));
    updateMode();
    toast('บันทึกการตั้งค่าแล้ว');
  } catch (err) {
    toast(err.message);
  }
});

let audioCtx = null;

function unlockAudio() {
  const AudioContextClass = window.AudioContext || window.webkitAudioContext;
  if (!AudioContextClass) return null;
  if (!audioCtx) audioCtx = new AudioContextClass();
  if (audioCtx.state === 'suspended') audioCtx.resume().catch(() => {});
  return audioCtx;
}

function playCoinSound() {
  return new Promise(resolve => {
    const ctx = unlockAudio();
    if (!ctx) return resolve();
    try {
      const now = ctx.currentTime;
      const playTone = (freq, start, duration, peak = 0.22) => {
        const osc = ctx.createOscillator();
        const gain = ctx.createGain();
        osc.type = 'sine';
        osc.frequency.setValueAtTime(freq, start);
        gain.gain.setValueAtTime(0.0001, start);
        gain.gain.exponentialRampToValueAtTime(peak, start + 0.015);
        gain.gain.exponentialRampToValueAtTime(0.0001, start + duration);
        osc.connect(gain);
        gain.connect(ctx.destination);
        osc.start(start);
        osc.stop(start + duration + 0.02);
      };
      // Classic bright two-note coin chime (B5 -> E6)
      playTone(987.77, now, 0.14, 0.22);
      playTone(1318.51, now + 0.085, 0.42, 0.24);
      setTimeout(resolve, 480);
    } catch {
      resolve();
    }
  });
}

function amountToThaiSpeech(satang, demoMode) {
  const baht = Math.floor(satang / 100);
  const rem = satang % 100;
  const prefix = demoMode ? 'ทดลอง ' : '';
  if (rem === 0) return `${prefix}ชำระเงิน ${baht} บาท`;
  return `${prefix}ชำระเงิน ${baht} บาท ${rem} สตางค์`;
}

let cachedVoices = [];

function refreshVoices() {
  if (!('speechSynthesis' in window)) return [];
  cachedVoices = speechSynthesis.getVoices() || [];
  updateVoiceStatus();
  return cachedVoices;
}

function findThaiVoice(voices = cachedVoices) {
  if (!voices.length && 'speechSynthesis' in window) {
    voices = speechSynthesis.getVoices() || [];
  }
  const norm = s => String(s || '').toLowerCase().replaceAll('_', '-');
  const thaiVoices = voices.filter(v => {
    const lang = norm(v.lang);
    const name = norm(v.name);
    return (
      lang === 'th-th' ||
      lang.startsWith('th-') ||
      lang === 'th' ||
      /thai|ไทย|premwadee|niwat|kanya|narisa|pattara|achara/.test(name)
    );
  });
  if (!thaiVoices.length) return null;
  return (
    thaiVoices.find(v => norm(v.name).includes('natural')) ||
    thaiVoices.find(v => norm(v.lang) === 'th-th' && v.localService) ||
    thaiVoices.find(v => norm(v.lang) === 'th-th') ||
    thaiVoices[0]
  );
}

function waitForVoices(timeoutMs = 1200) {
  if (!('speechSynthesis' in window)) return Promise.resolve([]);
  const existing = speechSynthesis.getVoices() || [];
  if (existing.length) {
    cachedVoices = existing;
    updateVoiceStatus();
    return Promise.resolve(existing);
  }
  return new Promise(resolve => {
    let done = false;
    const finish = () => {
      if (done) return;
      done = true;
      speechSynthesis.removeEventListener('voiceschanged', finish);
      cachedVoices = speechSynthesis.getVoices() || [];
      updateVoiceStatus();
      resolve(cachedVoices);
    };
    speechSynthesis.addEventListener('voiceschanged', finish);
    setTimeout(finish, timeoutMs);
  });
}

function updateVoiceStatus() {
  const el = $('voiceStatus');
  if (!el) return;
  if (!('speechSynthesis' in window)) {
    el.textContent = 'เบราว์เซอร์นี้ไม่รองรับเสียงพูด (Speech Synthesis)';
    return;
  }
  const voice = findThaiVoice();
  el.textContent = voice
    ? `เสียงภาษาไทยที่พร้อมใช้: ${voice.name} (${voice.lang})`
    : 'ไม่พบเสียงภาษาไทยในเบราว์เซอร์นี้ — แนะนำใช้ Microsoft Edge หรือติดตั้งชุดภาษาไทย (Thai) ในการตั้งค่าอุปกรณ์';
}

if ('speechSynthesis' in window) {
  refreshVoices();
  speechSynthesis.addEventListener('voiceschanged', refreshVoices);
}

async function announcePayment(p) {
  const voicesPromise = waitForVoices(1000);
  await playCoinSound();
  if (!('speechSynthesis' in window)) return;
  try {
    const voices = await voicesPromise;
    const thVoice = findThaiVoice(voices);
    const text = amountToThaiSpeech(p.amount, p.demo);
    speechSynthesis.cancel();
    setTimeout(() => {
      try {
        speechSynthesis.resume();
        const u = new SpeechSynthesisUtterance(text);
        u.lang = thVoice?.lang || 'th-TH';
        if (thVoice) u.voice = thVoice;
        u.rate = 0.98;
        u.pitch = 1;
        speechSynthesis.speak(u);
        if (!thVoice) {
          toast('ไม่พบเสียงภาษาไทยในอุปกรณ์นี้ แนะนำใช้ Microsoft Edge หรือติดตั้งเสียงภาษาไทย');
        }
      } catch {
        // Ignore speech synthesis errors on unsupported devices
      }
    }, 30);
  } catch {
    // Ignore speech synthesis errors on unsupported devices
  }
}

async function createPayment() {
  if (busy) return;
  if (amount() < 1) return toast('กรุณาระบุยอดเงิน');
  if (!demo && !config) return toast('กรุณาตั้งค่าบัญชีก่อน');
  unlockAudio();
  busy = true;
  $('create').disabled = true;
  try {
    const p = store.createPayment(amount(), demo);
    const payload = p.demo ? 'PAYLENS-DEMO:' + p.id : makeQR(p.config, p.amount);
    const qr = await globalThis.QRCode.toDataURL(payload, {
      width: 640,
      margin: 3,
      errorCorrectionLevel: 'M'
    });
    current = p;
    generation++;
    lastPayload = '';
    $('payQR').src = qr;
    $('modalAmount').textContent = fmt(p.amount) + ' บาท';
    $('demoBanner').hidden = !p.demo;
    $('simulate').hidden = !p.demo;
    $('scanPanel').hidden = false;
    $('successPanel').hidden = true;
    $('paymentModal').hidden = false;
    $('scanStatus').textContent = p.demo ? 'รายการทดลอง ใช้ปุ่มจำลองเพื่อดูผล' : 'หัน QR บนสลิปให้กล้อง';
    startCamera();
  } catch (e) {
    toast(e.message);
  } finally {
    busy = false;
    $('create').disabled = false;
  }
}

$('create').addEventListener('click', createPayment);

const canvas = document.createElement('canvas');
const ctx = canvas.getContext('2d', { willReadFrequently: true });

function stopCamera() {
  cancelAnimationFrame(raf);
  if (stream) stream.getTracks().forEach(t => t.stop());
  stream = null;
  $('video').srcObject = null;
}

async function startCamera() {
  stopCamera();
  const gen = generation;
  $('cameraPlaceholder').hidden = false;
  $('cameraPlaceholder').textContent = 'กำลังเปิดกล้อง';
  try {
    if (!navigator.mediaDevices?.getUserMedia) throw Error('ต้องใช้ HTTPS หรือ localhost');
    const s = await navigator.mediaDevices.getUserMedia({
      video: { facingMode: 'user', width: { ideal: 1280 } },
      audio: false
    });
    if (gen !== generation || $('paymentModal').hidden) {
      s.getTracks().forEach(t => t.stop());
      return;
    }
    stream = s;
    $('video').srcObject = s;
    await $('video').play();
    $('cameraPlaceholder').hidden = true;
    let frame = 0;
    function loop() {
      if (!stream || gen !== generation) return;
      const v = $('video');
      if (!current?.demo && !busy && v.readyState >= 2 && v.videoWidth > 0 && v.videoHeight > 0 && ++frame % 8 === 0) {
        const scale = Math.min(1, 800 / v.videoWidth);
        canvas.width = Math.round(v.videoWidth * scale);
        canvas.height = Math.round(v.videoHeight * scale);
        ctx.drawImage(v, 0, 0, canvas.width, canvas.height);
        const d = ctx.getImageData(0, 0, canvas.width, canvas.height);
        const q = globalThis.jsQR(d.data, d.width, d.height);
        if (q && !q.data.startsWith('000201') && q.data !== lastPayload) verify(q.data);
      }
      raf = requestAnimationFrame(loop);
    }
    raf = requestAnimationFrame(loop);
  } catch {
    if (gen !== generation) return;
    stopCamera();
    $('cameraPlaceholder').hidden = false;
    $('cameraPlaceholder').textContent = 'เปิดกล้องไม่ได้';
    $('scanStatus').textContent = 'กรุณาอนุญาตกล้องผ่าน HTTPS หรือ localhost';
  }
}

$('retryCamera').addEventListener('click', () => {
  lastPayload = '';
  startCamera();
});

async function verify(payload) {
  if (!current || current.demo || busy) return;
  busy = true;
  lastPayload = payload;
  $('scanStatus').textContent = 'กำลังบันทึก QR…';
  try {
    const p = await store.scanSlip(current.id, payload);
    success(p);
  } catch (e) {
    $('scanStatus').textContent = e.message;
    toast(e.message);
  } finally {
    busy = false;
  }
}

$('simulate').addEventListener('click', () => {
  if (!current || busy) return;
  unlockAudio();
  busy = true;
  try {
    success(store.simulatePayment(current.id));
  } catch (e) {
    toast(e.message);
  } finally {
    busy = false;
  }
});

function success(p) {
  generation++;
  stopCamera();
  current = p;
  $('scanPanel').hidden = true;
  $('successPanel').hidden = false;
  $('successTitle').textContent = p.demo ? 'จำลองการชำระสำเร็จ' : 'ยืนยันการชำระเงินแล้ว';
  $('successAmount').textContent = fmt(p.amount) + ' บาท';
  announcePayment(p);
  digits = '';
  showAmount();
  loadHistory();
}

function closePayment() {
  if (busy) return toast('กรุณารอการตรวจสอบ');
  const p = current;
  generation++;
  stopCamera();
  $('paymentModal').hidden = true;
  current = null;
  if (['pending', 'review'].includes(p?.status)) {
    try {
      store.cancelPayment(p.id);
    } catch (e) {
      toast(e.message);
    }
  }
  loadHistory();
}

$('closeModal').addEventListener('click', closePayment);
$('done').addEventListener('click', closePayment);
$('testVoice').addEventListener('click', () => {
  unlockAudio();
  announcePayment({ amount: 2500, demo: false });
});
document.addEventListener('keydown', e => {
  if (e.key === 'Escape' && !$('paymentModal').hidden) closePayment();
});

showAmount();
fillSettings();
loadHistory();
updateVoiceStatus();
