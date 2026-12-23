const encoder = new TextEncoder();
const decoder = new TextDecoder();

function byteLength(s) {
  return encoder.encode(s).length;
}

export function crc16(s) {
  let crc = 0xffff;
  for (const b of encoder.encode(s)) {
    crc ^= b << 8;
    for (let i = 0; i < 8; i++) {
      crc = (crc & 0x8000) ? ((crc << 1) ^ 0x1021) & 0xffff : (crc << 1) & 0xffff;
    }
  }
  return crc.toString(16).toUpperCase().padStart(4, '0');
}

export function tlv(tag, value) {
  const len = byteLength(value);
  if (!/^\d{2}$/.test(tag) || len > 99) throw Error('ข้อมูล QR ไม่ถูกต้อง');
  return tag + String(len).padStart(2, '0') + value;
}

export function parseTLV(s) {
  const b = encoder.encode(s);
  const out = [];
  let i = 0;
  while (i < b.length) {
    if (i + 4 > b.length) throw Error('ข้อมูล QR ไม่ครบ');
    const h = decoder.decode(b.subarray(i, i + 4));
    if (!/^\d{4}$/.test(h)) throw Error('รูปแบบ QR ไม่ถูกต้อง');
    const n = Number(h.slice(2));
    i += 4;
    if (i + n > b.length) throw Error('ข้อมูล QR ไม่ครบ');
    out.push([h.slice(0, 2), decoder.decode(b.subarray(i, i + n))]);
    i += n;
  }
  if (new Set(out.map(x => x[0])).size !== out.length) throw Error('QR มีข้อมูลซ้ำ');
  return out;
}

export function normalizePromptPay(input) {
  const raw = String(input ?? '').trim();
  if (!/^[+\d ()-]+$/.test(raw)) throw Error('กรุณาระบุหมายเลขพร้อมเพย์ให้ถูกต้อง');
  let id = raw.replace(/[ ()-]/g, '');
  if (/^\+66[689]\d{8}$/.test(id)) id = '0' + id.slice(3);
  if (!/^0[689]\d{8}$|^\d{13}$|^\d{15}$/.test(id)) {
    throw Error('กรุณาระบุเบอร์มือถือ 10 หลัก หรือเลขพร้อมเพย์ 13 หรือ 15 หลัก');
  }
  return id;
}

export function makeQR(config, satang) {
  if (!Number.isSafeInteger(satang) || satang < 1 || satang > 99999999) {
    throw Error('ยอดเงินไม่ถูกต้อง');
  }
  const id = normalizePromptPay(config.proxy);
  let tag, value;
  if (/^0[689]\d{8}$/.test(id)) {
    tag = '01';
    value = '0066' + id.slice(1);
  } else if (/^\d{13}$/.test(id)) {
    tag = '02';
    value = id;
  } else {
    tag = '03';
    value = id;
  }
  const f = [
    ['00', '01'],
    ['01', '12'],
    ['29', tlv('00', 'A000000677010111') + tlv(tag, value)],
    ['53', '764'],
    ['54', (satang / 100).toFixed(2)],
    ['58', 'TH']
  ];
  const body = f.map(([k, v]) => tlv(k, v)).join('') + '6304';
  return body + crc16(body);
}
