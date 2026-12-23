const PLACE_TOKENS = ['', 'sip', 'roi', 'phan', 'muen', 'saen'];

export function integerToThaiTokens(num) {
  if (!Number.isSafeInteger(num) || num < 0 || num > 999999) {
    throw Error('จำนวนเงินไม่รองรับ');
  }
  if (num === 0) return ['0'];
  const digits = String(num).split('').map(Number);
  const len = digits.length;
  const tokens = [];

  for (let i = 0; i < len; i++) {
    const d = digits[i];
    const place = len - 1 - i; // 0=ones, 1=tens, 2=hundreds, ...
    if (d === 0) continue;

    if (place === 1) {
      if (d === 1) {
        tokens.push('sip');
      } else if (d === 2) {
        tokens.push('yi', 'sip');
      } else {
        tokens.push(String(d), 'sip');
      }
    } else if (place === 0) {
      if (d === 1 && len > 1) {
        tokens.push('et');
      } else {
        tokens.push(String(d));
      }
    } else {
      tokens.push(String(d), PLACE_TOKENS[place]);
    }
  }
  return tokens;
}

export function amountToThaiTokens(satang, demo = false) {
  if (!Number.isSafeInteger(satang) || satang < 1 || satang > 99999999) {
    throw Error('ยอดเงินไม่ถูกต้อง');
  }
  const baht = Math.floor(satang / 100);
  const rem = satang % 100;
  const tokens = [];
  if (demo) tokens.push('demo');
  tokens.push('pay');
  if (baht > 0) {
    tokens.push(...integerToThaiTokens(baht), 'baht');
  }
  if (rem > 0) {
    tokens.push(...integerToThaiTokens(rem), 'satang');
  }
  return tokens;
}
