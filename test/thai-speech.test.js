import test from 'node:test';
import assert from 'node:assert/strict';
import { integerToThaiTokens, amountToThaiTokens } from '../thai-speech.js';

test('Thai integer grammar handles 0, 1, 10, 11, 21, 101, 25000', () => {
  assert.deepEqual(integerToThaiTokens(0), ['0']);
  assert.deepEqual(integerToThaiTokens(1), ['1']);
  assert.deepEqual(integerToThaiTokens(10), ['sip']);
  assert.deepEqual(integerToThaiTokens(11), ['sip', 'et']);
  assert.deepEqual(integerToThaiTokens(20), ['yi', 'sip']);
  assert.deepEqual(integerToThaiTokens(21), ['yi', 'sip', 'et']);
  assert.deepEqual(integerToThaiTokens(101), ['1', 'roi', 'et']);
  assert.deepEqual(integerToThaiTokens(25000), ['2', 'muen', '5', 'phan']);
  assert.deepEqual(integerToThaiTokens(100000), ['1', 'saen']);
});

test('amountToThaiTokens formats baht, satang, and demo prefix', () => {
  assert.deepEqual(amountToThaiTokens(2000, false), ['pay', 'yi', 'sip', 'baht']);
  assert.deepEqual(amountToThaiTokens(2550, true), ['demo', 'pay', 'yi', 'sip', '5', 'baht', '5', 'sip', 'satang']);
  assert.deepEqual(amountToThaiTokens(50, false), ['pay', '5', 'sip', 'satang']);
});
