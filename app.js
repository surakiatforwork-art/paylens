import { makeQR } from './qr.js';
import { createStore } from './store.js';
import { amountToThaiTokens } from './thai-speech.js';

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

const clipCache = new Map();
const clipPromises = new Map();

function trimSilence(buffer, threshold = 0.012) {
  const ch = buffer.getChannelData(0);
  const len = ch.length;
  let start = 0;
  let end = len - 1;
  while (start < len && Math.abs(ch[start]) < threshold) start++;
  while (end > start && Math.abs(ch[end]) < threshold) end--;
  // Keep a tiny natural cushion around the speech
  const padStart = Math.min(start, Math.floor(buffer.sampleRate * 0.015));
  const padEnd = Math.min(len - 1 - end, Math.floor(buffer.sampleRate * 0.04));
  const s = Math.max(0, start - padStart);
  const e = Math.min(len, end + padEnd + 1);
  return { offset: s / buffer.sampleRate, duration: Math.max(0.05, (e - s) / buffer.sampleRate) };
}

async function loadClip(token, ctx) {
  if (clipCache.has(token)) return clipCache.get(token);
  if (clipPromises.has(token)) return clipPromises.get(token);
  const p = (async () => {
    const res = await fetch(`./audio/th/${token}.mp3`);
    if (!res.ok) throw Error(`Missing audio clip: ${token}`);
    const data = await res.arrayBuffer();
    const buffer = await ctx.decodeAudioData(data);
    const clip = { buffer, ...trimSilence(buffer) };
    clipCache.set(token, clip);
    return clip;
  })();
  clipPromises.set(token, p);
  try {
    return await p;
  } catch (err) {
    clipPromises.delete(token);
    throw err;
  }
}

async function playThaiClips(tokens, ctx) {
  const clips = await Promise.all(tokens.map(t => loadClip(t, ctx)));
  let when = ctx.currentTime + 0.02;
  for (const clip of clips) {
    const src = ctx.createBufferSource();
    src.buffer = clip.buffer;
    src.connect(ctx.destination);
    src.start(when, clip.offset, clip.duration);
    when += clip.duration + 0.015;
  }
}

function updateVoiceStatus() {
  const el = $('voiceStatus');
  if (!el) return;
  el.textContent = 'เสียงภาษาไทยพร้อมใช้งาน (Premwadee Neural ในตัวแอป)';
}

function fallbackSpeech(satang, demoMode) {
  if (!('speechSynthesis' in window)) return;
  try {
    speechSynthesis.cancel();
    const u = new SpeechSynthesisUtterance(amountToThaiSpeech(satang, demoMode));
    u.lang = 'th-TH';
    speechSynthesis.speak(u);
  } catch {
    // Ignore speech synthesis errors on unsupported devices
  }
}

async function announcePayment(p) {
  const ctx = unlockAudio();
  const tokens = amountToThaiTokens(p.amount, p.demo);
  // Preload clips in parallel while coin SFX plays
  const clipsReady = ctx ? Promise.all(tokens.map(t => loadClip(t, ctx))).catch(() => null) : Promise.resolve(null);
  await playCoinSound();
  if (!ctx) {
    fallbackSpeech(p.amount, p.demo);
    return;
  }
  const clips = await clipsReady;
  if (!clips) {
    fallbackSpeech(p.amount, p.demo);
    return;
  }
  try {
    await playThaiClips(tokens, ctx);
  } catch {
    fallbackSpeech(p.amount, p.demo);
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
    $('scanStatus').textContent = p.demo ? 'รายการทดลอง กดปุ่มจำลองเพื่อทดสอบเสียง' : 'ยื่น QR บนสลิปให้ตรงกรอบ · แตะจอเพื่อโฟกัส';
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
let facingMode = 'user';
let activeTrack = null;
let barcodeDetector = null;
let detectorChecked = false;
let decoding = false;

async function getBarcodeDetector() {
  if (detectorChecked) return barcodeDetector;
  detectorChecked = true;
  if (!('BarcodeDetector' in window)) return null;
  try {
    const formats = await window.BarcodeDetector.getSupportedFormats();
    if (formats.includes('qr_code')) {
      barcodeDetector = new window.BarcodeDetector({ formats: ['qr_code'] });
    }
  } catch {
    barcodeDetector = null;
  }
  return barcodeDetector;
}

async function applyFastFocus(track, point = null) {
  if (!track || typeof track.getCapabilities !== 'function') return;
  try {
    const caps = track.getCapabilities();
    const advanced = {};
    if (Array.isArray(caps.focusMode)) {
      if (point && caps.focusMode.includes('single-shot')) {
        advanced.focusMode = 'single-shot';
      } else if (caps.focusMode.includes('continuous')) {
        advanced.focusMode = 'continuous';
      } else if (caps.focusMode.includes('auto')) {
        advanced.focusMode = 'auto';
      }
    }
    if (point && caps.pointsOfInterest) {
      advanced.pointsOfInterest = [point];
    }
    if (Object.keys(advanced).length) {
      await track.applyConstraints({ advanced: [advanced] });
    }
    if (point && Array.isArray(caps.focusMode) && caps.focusMode.includes('continuous')) {
      setTimeout(() => {
        track.applyConstraints({ advanced: [{ focusMode: 'continuous' }] }).catch(() => {});
      }, 650);
    }
  } catch {
    // Ignore unsupported camera constraints
  }
}

function showFocusRing(x, y) {
  const ring = $('focusRing');
  if (!ring) return;
  ring.style.left = `${x}px`;
  ring.style.top = `${y}px`;
  ring.hidden = false;
  ring.style.animation = 'none';
  // Force reflow to restart animation cleanly
  void ring.offsetWidth;
  ring.style.animation = '';
}

function stopCamera() {
  cancelAnimationFrame(raf);
  if (stream) stream.getTracks().forEach(t => t.stop());
  stream = null;
  activeTrack = null;
  decoding = false;
  $('video').srcObject = null;
  $('viewfinder').classList.remove('detected');
}

function decodeWithJsQR(v, fullFrame, attemptInvert) {
  const vw = v.videoWidth;
  const vh = v.videoHeight;
  let sx = 0, sy = 0, sw = vw, sh = vh;
  if (!fullFrame) {
    // Center ROI matches the visible reticle for 3-4x faster decoding
    const side = Math.min(vw, vh) * 0.76;
    sw = side;
    sh = side;
    sx = (vw - side) / 2;
    sy = (vh - side) / 2;
  }
  const maxDim = fullFrame ? 720 : 540;
  const scale = Math.min(1, maxDim / Math.max(sw, sh));
  canvas.width = Math.max(1, Math.round(sw * scale));
  canvas.height = Math.max(1, Math.round(sh * scale));
  ctx.drawImage(v, sx, sy, sw, sh, 0, 0, canvas.width, canvas.height);
  const d = ctx.getImageData(0, 0, canvas.width, canvas.height);
  return globalThis.jsQR(d.data, d.width, d.height, {
    inversionAttempts: attemptInvert ? 'attemptBoth' : 'dontInvert'
  })?.data || null;
}

async function startCamera() {
  stopCamera();
  const gen = generation;
  $('video').classList.toggle('mirror', facingMode === 'user');
  $('cameraPlaceholder').hidden = false;
  $('cameraPlaceholder').textContent = 'กำลังเปิดกล้อง';
  const detector = await getBarcodeDetector();
  const badge = $('cameraBadge');
  if (badge) {
    badge.textContent = detector ? 'Fast Auto' : 'Fast ROI';
    badge.hidden = false;
  }
  try {
    if (!navigator.mediaDevices?.getUserMedia) throw Error('ต้องใช้ HTTPS หรือ localhost');
    const s = await navigator.mediaDevices.getUserMedia({
      video: {
        facingMode: { ideal: facingMode },
        width: { ideal: 1280 },
        height: { ideal: 720 }
      },
      audio: false
    });
    if (gen !== generation || $('paymentModal').hidden) {
      s.getTracks().forEach(t => t.stop());
      return;
    }
    stream = s;
    activeTrack = s.getVideoTracks()[0] || null;
    applyFastFocus(activeTrack);
    $('video').srcObject = s;
    await $('video').play();
    $('cameraPlaceholder').hidden = true;
    let tick = 0;
    let lastScan = 0;
    function loop(ts) {
      if (!stream || gen !== generation) return;
      const v = $('video');
      const interval = detector ? 65 : 85;
      if (!current?.demo && !busy && !decoding && v.readyState >= 2 && v.videoWidth > 0 && v.videoHeight > 0 && ts - lastScan >= interval) {
        lastScan = ts;
        tick++;
        decoding = true;
        (async () => {
          try {
            let code = null;
            if (detector) {
              const found = await detector.detect(v);
              code = found?.[0]?.rawValue || null;
            } else {
              const fullFrame = tick % 4 === 0;
              const attemptInvert = tick % 5 === 0;
              code = decodeWithJsQR(v, fullFrame, attemptInvert);
            }
            if (code && !code.startsWith('000201') && code !== lastPayload && gen === generation) {
              $('viewfinder').classList.add('detected');
              navigator.vibrate?.(40);
              verify(code);
            }
          } catch {
            // Skip failed frame and retry next tick
          } finally {
            decoding = false;
          }
        })();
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

$('viewfinder').addEventListener('click', e => {
  const rect = e.currentTarget.getBoundingClientRect();
  const relX = (e.clientX - rect.left) / rect.width;
  const relY = (e.clientY - rect.top) / rect.height;
  showFocusRing(e.clientX - rect.left, e.clientY - rect.top);
  const mappedX = facingMode === 'user' ? 1 - relX : relX;
  applyFastFocus(activeTrack, { x: Math.min(1, Math.max(0, mappedX)), y: Math.min(1, Math.max(0, relY)) });
});

$('switchCamera').addEventListener('click', () => {
  facingMode = facingMode === 'user' ? 'environment' : 'user';
  lastPayload = '';
  startCamera();
});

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
