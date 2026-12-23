import { makeQR } from './qr.js';
import { createStore } from './store.js';
import { amountToThaiTokens } from './thai-speech.js';
import { prepareZXingModule, readBarcodes } from './vendor/zxing-reader.js';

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
  check: '<path d="m4 12 5 5L20 6"/>',
  download: '<path d="M12 3v12m0 0-4-4m4 4 4-4M4 17v2a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-2"/>'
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
const ZOOM_STEPS = [1, 1.5, 2, 3];
const ZXING_OPTS = {
  formats: ['QRCode'],
  tryHarder: true,
  tryRotate: true,
  tryInvert: true,
  tryDownscale: true,
  maxNumberOfSymbols: 1
};
let facingMode = localStorage.getItem('paylens-camera') || 'user';
let zoomIndex = 0;
let activeTrack = null;
let hasAutofocus = false;
let hasHardwareZoom = false;
let zxingReady = null;
let barcodeDetector = null;
let detectorChecked = false;
let decoding = false;
let lastRejectAt = 0;
let feedbackTimer;

function initZXing() {
  if (zxingReady !== null) return zxingReady;
  try {
    zxingReady = Promise.resolve(
      prepareZXingModule({
        overrides: {
          locateFile: path => new URL('./vendor/' + path, import.meta.url).href
        },
        fireImmediately: true
      })
    )
      .then(mod => Boolean(mod))
      .catch(() => false);
  } catch {
    zxingReady = Promise.resolve(false);
  }
  return zxingReady;
}

function playErrorSound() {
  const audio = unlockAudio();
  if (!audio) return;
  try {
    const now = audio.currentTime;
    const tone = (freq, start, dur) => {
      const osc = audio.createOscillator();
      const gain = audio.createGain();
      osc.type = 'triangle';
      osc.frequency.setValueAtTime(freq, start);
      gain.gain.setValueAtTime(0.0001, start);
      gain.gain.exponentialRampToValueAtTime(0.18, start + 0.015);
      gain.gain.exponentialRampToValueAtTime(0.0001, start + dur);
      osc.connect(gain);
      gain.connect(audio.destination);
      osc.start(start);
      osc.stop(start + dur + 0.02);
    };
    tone(300, now, 0.12);
    tone(210, now + 0.13, 0.18);
  } catch {
    // Ignore audio errors
  }
}

function defaultSearchHint() {
  if (current?.demo) return 'โหมดทดลอง · กดปุ่มจำลองด้านล่าง';
  return hasAutofocus
    ? 'จ่อ QR เล็กบนสลิปเข้ากรอบ · แตะจอเพื่อโฟกัส'
    : 'ถอยสลิปจนภาพชัด · ซูม 2x หรือสลับกล้องหลัง';
}

function setScanFeedback(type, message, autoResetMs = 0) {
  const vf = $('viewfinder');
  const fb = $('scanFeedback');
  clearTimeout(feedbackTimer);
  vf.classList.remove('detected', 'warn', 'error');
  if (type === 'ok') vf.classList.add('detected');
  else if (type === 'warn') vf.classList.add('warn');
  else if (type === 'error') vf.classList.add('error');
  if (fb) {
    fb.className = 'scanfeedback' + (type && type !== 'idle' ? ' ' + type : '');
    fb.textContent = message;
    fb.hidden = false;
  }
  if (autoResetMs > 0) {
    feedbackTimer = setTimeout(() => {
      if (stream && !busy) {
        setScanFeedback('idle', defaultSearchHint());
      }
    }, autoResetMs);
  }
}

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

let softwareZoom = 1;
let focusTimer;

async function applyZoom(level) {
  const track = activeTrack;
  const btn = $('zoomCamera');
  if (btn) btn.textContent = `ซูม ${level}x`;
  if (track && hasHardwareZoom) {
    const { zoom } = track.getCapabilities();
    const target = Math.min(zoom.max, Math.max(zoom.min, level));
    try {
      await track.applyConstraints({ advanced: [{ zoom: target }] });
    } catch {
      // Read back the previous zoom if the camera rejected this step.
    }
  }
  if (track !== activeTrack) return;
  const actual = track?.getSettings?.().zoom || 1;
  softwareZoom = Math.max(1, level / actual);
  $('video').style.setProperty('--zoom', String(softwareZoom));
  if (hasAutofocus) await applyFastFocus(track);
}

function sensorPoint(video, rect, x, y, mirrored, zoom) {
  const w = video.videoWidth, h = video.videoHeight;
  if (!w || !h) return null;
  // The preview uses centered object-fit: cover followed by CSS scale.
  const scale = Math.max(rect.width / w, rect.height / h) * zoom;
  const clamp = n => Math.min(1, Math.max(0, n));
  return {
    x: clamp(0.5 + (mirrored ? -1 : 1) * (x - rect.width / 2) / (w * scale)),
    y: clamp(0.5 + (y - rect.height / 2) / (h * scale))
  };
}

async function applyFastFocus(track, point = null) {
  if (!track || track !== activeTrack) return false;
  clearTimeout(focusTimer);
  const caps = track.getCapabilities();
  const modes = caps.focusMode || [];
  const order = point ? ['single-shot', 'continuous', 'auto'] : ['continuous', 'auto', 'single-shot'];
  const focusMode = order.find(mode => modes.includes(mode));
  if (!focusMode) return false;
  const zoom = track.getSettings?.().zoom;
  const base = hasHardwareZoom && zoom ? { zoom } : {};
  const canTarget = caps.pointsOfInterest || navigator.mediaDevices?.getSupportedConstraints?.().pointsOfInterest;
  const options = [];
  if (canTarget) options.push({ focusMode, pointsOfInterest: [point || { x: 0.5, y: 0.5 }] });
  options.push({ focusMode });
  if (focusMode === 'single-shot' && modes.includes('continuous')) options.push({ focusMode: 'continuous' });
  for (const option of options) {
    if (track !== activeTrack) return false;
    try {
      await track.applyConstraints({ advanced: [{ ...base, ...option }] });
      const applied = track.getSettings?.().focusMode;
      if (applied && applied !== option.focusMode) continue;
      if (option.focusMode === 'single-shot' && modes.includes('continuous')) {
        focusTimer = setTimeout(() => applyFastFocus(track), 1500);
      }
      return true;
    } catch {
      // Retry without optional point metering on cameras that reject it.
    }
  }
  return false;
}

function showFocusRing(x, y) {
  const ring = $('focusRing');
  if (!ring) return;
  ring.style.left = `${x}px`;
  ring.style.top = `${y}px`;
  ring.hidden = false;
  ring.style.animation = 'none';
  void ring.offsetWidth;
  ring.style.animation = '';
}

function stopCamera() {
  clearTimeout(focusTimer);
  softwareZoom = 1;
  cancelAnimationFrame(raf);
  clearTimeout(feedbackTimer);
  if (stream) stream.getTracks().forEach(t => t.stop());
  stream = null;
  activeTrack = null;
  hasAutofocus = false;
  hasHardwareZoom = false;
  decoding = false;
  $('video').srcObject = null;
  $('video').style.setProperty('--zoom', '1');
  $('viewfinder').classList.remove('detected', 'warn', 'error');
  const fb = $('scanFeedback');
  if (fb) fb.hidden = true;
}

function drawCropToCanvas(v, fullFrame) {
  const vw = v.videoWidth;
  const vh = v.videoHeight;
  const swZoom = softwareZoom;
  let sx = 0, sy = 0, sw = vw, sh = vh;
  if (!fullFrame || swZoom > 1) {
    const cropFactor = fullFrame ? (1 / swZoom) : (0.68 / swZoom);
    const side = Math.min(vw, vh) * Math.min(1, cropFactor);
    sw = fullFrame ? vw / swZoom : side;
    sh = fullFrame ? vh / swZoom : side;
    sx = (vw - sw) / 2;
    sy = (vh - sh) / 2;
  }
  // Preserve 1:1 sensor pixels on center ROI for tiny slip Mini-QRs
  const maxDim = fullFrame ? 1280 : 1080;
  const scale = Math.min(1, maxDim / Math.max(sw, sh));
  canvas.width = Math.max(1, Math.round(sw * scale));
  canvas.height = Math.max(1, Math.round(sh * scale));
  ctx.drawImage(v, sx, sy, sw, sh, 0, 0, canvas.width, canvas.height);
}

async function decodeWithZXing(v, fullFrame) {
  drawCropToCanvas(v, fullFrame);
  const imgData = ctx.getImageData(0, 0, canvas.width, canvas.height);
  const results = await readBarcodes(imgData, ZXING_OPTS);
  return results?.[0]?.text || null;
}

function decodeWithJsQR(v, fullFrame, attemptInvert) {
  drawCropToCanvas(v, fullFrame);
  const d = ctx.getImageData(0, 0, canvas.width, canvas.height);
  return globalThis.jsQR(d.data, d.width, d.height, {
    inversionAttempts: attemptInvert ? 'attemptBoth' : 'dontInvert'
  })?.data || null;
}

async function openCameraStream() {
  const candidates = [
    {
      video: {
        facingMode: { ideal: facingMode },
        width: { ideal: 1920 },
        height: { ideal: 1080 }
      },
      audio: false
    },
    { video: { facingMode: { ideal: facingMode } }, audio: false },
    { video: true, audio: false }
  ];
  let lastErr;
  for (const constraints of candidates) {
    try {
      return await navigator.mediaDevices.getUserMedia(constraints);
    } catch (err) {
      lastErr = err;
      if (err?.name === 'NotAllowedError' || err?.name === 'PermissionDeniedError') throw err;
    }
  }
  throw lastErr || Error('เปิดกล้องไม่ได้');
}

async function startCamera() {
  stopCamera();
  const gen = generation;
  $('video').classList.toggle('mirror', facingMode === 'user');
  $('cameraPlaceholder').hidden = false;
  $('cameraPlaceholder').textContent = 'กำลังเปิดกล้อง';
  const enginesPromise = Promise.all([initZXing(), getBarcodeDetector()]);
  try {
    if (!navigator.mediaDevices?.getUserMedia) throw Error('ต้องใช้ HTTPS หรือ localhost');
    const s = await openCameraStream();
    if (gen !== generation || $('paymentModal').hidden) {
      s.getTracks().forEach(t => t.stop());
      return;
    }
    stream = s;
    activeTrack = s.getVideoTracks()[0] || null;
    const caps = activeTrack && typeof activeTrack.getCapabilities === 'function'
      ? activeTrack.getCapabilities()
      : {};
    hasAutofocus = Array.isArray(caps.focusMode) &&
      caps.focusMode.some(m => m === 'continuous' || m === 'single-shot' || m === 'auto');
    hasHardwareZoom = Boolean(caps.zoom && caps.zoom.max > caps.zoom.min);

    const video = $('video');
    video.classList.toggle('mirror', (activeTrack?.getSettings?.().facingMode || facingMode) === 'user');
    video.srcObject = s;
    await video.play();
    if (gen !== generation || stream !== s) return;
    await applyZoom(ZOOM_STEPS[zoomIndex]);
    if (gen !== generation || stream !== s) return;
    $('cameraPlaceholder').hidden = true;
    $('cameraPlaceholder').hidden = true;
    setScanFeedback('idle', defaultSearchHint());

    let hasWasm = false;
    let detector = null;
    const updateBadge = () => {
      const badge = $('cameraBadge');
      if (badge) {
        const focusLabel = hasAutofocus ? 'AF' : 'Auto N/A';
        const engineLabel = hasWasm ? 'WASM C++' : detector ? 'Fast Auto' : 'Fast ROI';
        badge.textContent = `${focusLabel} · ${engineLabel}`;
        badge.hidden = false;
      }
    };
    updateBadge();
    enginesPromise.then(([w, d]) => {
      if (gen !== generation) return;
      hasWasm = w;
      detector = d;
      updateBadge();
    });

    $('scanStatus').textContent = defaultSearchHint();

    let tick = 0;
    let lastScan = 0;
    function loop(ts) {
      if (!stream || gen !== generation) return;
      const v = $('video');
      const interval = hasWasm ? 55 : detector ? 65 : 85;
      if (!current?.demo && !busy && !decoding && v.readyState >= 2 && v.videoWidth > 0 && v.videoHeight > 0 && ts - lastScan >= interval) {
        lastScan = ts;
        tick++;
        decoding = true;
        (async () => {
          try {
            let code = null;
            if (hasWasm) {
              const fullFrame = tick % 2 === 1;
              code = await decodeWithZXing(v, fullFrame);
            } else if (detector) {
              const found = await detector.detect(v);
              code = found?.[0]?.rawValue || null;
              if (!code && tick % 2 === 0) {
                drawCropToCanvas(v, false);
                const roiFound = await detector.detect(canvas);
                code = roiFound?.[0]?.rawValue || null;
              }
            } else {
              const fullFrame = tick % 3 === 0;
              const attemptInvert = tick % 5 === 0;
              code = decodeWithJsQR(v, fullFrame, attemptInvert);
            }
            if (code && gen === generation) {
              const now = Date.now();
              const isSameRecent = code === lastPayload && now - lastRejectAt < 2500;
              if (!isSameRecent) {
                if (code.startsWith('000201') || code.startsWith('PAYLENS-DEMO:')) {
                  lastPayload = code;
                  lastRejectAt = now;
                  playErrorSound();
                  navigator.vibrate?.(35);
                  setScanFeedback('warn', 'อ่านเจอ QR รับเงิน — กรุณายื่น QR บนสลิปโอนเงิน', 2600);
                  $('scanStatus').textContent = 'ตรวจพบ QR รับเงิน (ไม่ใช่สลิปโอนเงิน)';
                } else {
                  verify(code);
                }
              }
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
  } catch (err) {
    if (gen !== generation) return;
    stopCamera();
    $('cameraPlaceholder').hidden = false;
    $('cameraPlaceholder').textContent = 'เปิดกล้องไม่ได้';
    const msg =
      err?.name === 'NotAllowedError' || err?.name === 'PermissionDeniedError'
        ? 'ยังไม่ได้อนุญาตสิทธิ์กล้อง กรุณากดอนุญาตในเบราว์เซอร์'
        : err?.name === 'NotReadableError'
          ? 'กล้องถูกใช้งานโดยแอปหรือแท็บอื่นอยู่'
          : err?.name === 'NotFoundError'
            ? 'ไม่พบกล้องบนอุปกรณ์นี้'
            : err?.message || 'กรุณาอนุญาตกล้องผ่าน HTTPS หรือ localhost';
    $('scanStatus').textContent = msg;
  }
}

$('viewfinder').addEventListener('click', async e => {
  const rect = e.currentTarget.getBoundingClientRect();
  const x = e.clientX - rect.left, y = e.clientY - rect.top;
  const video = $('video');
  const point = sensorPoint(video, rect, x, y, video.classList.contains('mirror'), softwareZoom);
  const track = activeTrack;
  if (!track || !point) return;
  const ok = hasAutofocus && await applyFastFocus(track, point);
  if (track !== activeTrack) return;
  if (ok) {
    showFocusRing(x, y);
    setScanFeedback('idle', 'ส่งคำสั่งโฟกัสแล้ว · ถ้ายังเบลอให้ถอยสลิปออก', 1800);
  } else {
    setScanFeedback('idle', 'ปรับโฟกัสไม่ได้ · ถอยสลิปออกแล้วซูม 2x หรือสลับกล้องหลัง', 3000);
  }
});

$('zoomCamera').addEventListener('click', () => {
  zoomIndex = (zoomIndex + 1) % ZOOM_STEPS.length;
  applyZoom(ZOOM_STEPS[zoomIndex]);
});

$('switchCamera').addEventListener('click', () => {
  facingMode = facingMode === 'user' ? 'environment' : 'user';
  localStorage.setItem('paylens-camera', facingMode);
  zoomIndex = 0;
  lastPayload = '';
  lastRejectAt = 0;
  startCamera();
});

$('retryCamera').addEventListener('click', () => {
  lastPayload = '';
  lastRejectAt = 0;
  startCamera();
});

async function verify(payload) {
  if (!current || current.demo || busy) return;
  busy = true;
  lastPayload = payload;
  lastRejectAt = Date.now();
  setScanFeedback('ok', 'อ่าน QR ได้แล้ว กำลังตรวจสอบ…');
  $('scanStatus').textContent = 'กำลังตรวจสอบสลิป…';
  try {
    const p = await store.scanSlip(current.id, payload);
    navigator.vibrate?.(40);
    success(p);
  } catch (e) {
    const isDuplicate = e.message.includes('ใช้กับรายการอื่น');
    playErrorSound();
    navigator.vibrate?.(isDuplicate ? [80, 50, 80] : 40);
    setScanFeedback(
      isDuplicate ? 'error' : 'warn',
      isDuplicate ? 'สลิปซ้ำ! QR นี้ถูกใช้กับรายการอื่นแล้ว' : 'อ่าน QR ได้แล้ว แต่ไม่ใช่สลิปโอนเงิน',
      2800
    );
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

async function loadLatestApkRelease() {
  const fallbackUrl = 'https://github.com/surakiatforwork-art/paylens/releases/latest';
  try {
    const res = await fetch('https://api.github.com/repos/surakiatforwork-art/paylens/releases/latest', {
      headers: { Accept: 'application/vnd.github+json' }
    });
    if (!res.ok) return;
    const data = await res.json();
    const tag = data?.tag_name || '';
    const apk = Array.isArray(data?.assets)
      ? data.assets.find(a => typeof a?.name === 'string' && a.name.toLowerCase().endsWith('.apk'))
      : null;
    const targetUrl = apk?.browser_download_url || data?.html_url || fallbackUrl;
    const sizeMb = apk?.size ? ` · ${(apk.size / (1024 * 1024)).toFixed(1)} MB` : '';
    const label = tag ? `ดาวน์โหลด APK ${tag}` : 'ดาวน์โหลด APK ล่าสุด';
    const meta = tag
      ? `เวอร์ชันล่าสุด ${tag}${sizeMb} · กล้อง Native + ML Kit`
      : 'กล้อง Native + ML Kit โฟกัสไวและแม่นกว่าเว็บ';

    for (const id of ['downloadApkBtn', 'downloadApkSettingsBtn']) {
      const btn = $(id);
      if (btn) btn.href = targetUrl;
    }
    for (const id of ['downloadApkLabel', 'downloadApkSettingsLabel']) {
      const el = $(id);
      if (el) el.textContent = label;
    }
    for (const id of ['apkMeta', 'apkSettingsMeta']) {
      const el = $(id);
      if (el) el.textContent = meta;
    }
  } catch {
    // Keep fallback GitHub Releases link silently
  }
}

showAmount();
fillSettings();
loadHistory();
updateVoiceStatus();
initZXing();
loadLatestApkRelease();
