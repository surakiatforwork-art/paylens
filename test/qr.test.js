import test from 'node:test';
import assert from 'node:assert/strict';
import {crc16,makeQR,parseTLV,normalizePromptPay} from '../qr.js';
test('CRC-16/CCITT-FALSE reference vector',()=>assert.equal(crc16('123456789'),'29B1'));
test('dynamic PromptPay mobile QR contains amount and valid checksum',()=>{
 const qr=makeQR({type:'promptpay',proxy:'0812345678'},12345), f=new Map(parseTLV(qr));
 assert.equal(f.get('01'),'12');assert.equal(f.get('54'),'123.45');
 assert.equal(new Map(parseTLV(f.get('29'))).get('01'),'0066812345678');
 assert.equal(crc16(qr.slice(0,-4)),qr.slice(-4));
});
test('normalizes PromptPay numbers and builds ID and wallet QR',()=>{
 assert.equal(normalizePromptPay('+66 81 234 5678'),'0812345678');
 for(const [proxy,tag] of [['1234567890123','02'],['123456789012345','03']]){
  const f=new Map(parseTLV(makeQR({proxy},999)));
  assert.equal(f.get('54'),'9.99');
  assert.equal(new Map(parseTLV(f.get('29'))).get(tag),proxy);
 }
});
test('reject invalid amounts and identifiers',()=>{
 assert.throws(()=>makeQR({type:'promptpay',proxy:'123'},100));
 assert.throws(()=>makeQR({type:'promptpay',proxy:'0812345678'},0));
});
