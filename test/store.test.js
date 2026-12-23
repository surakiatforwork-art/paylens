import test from 'node:test';
import assert from 'node:assert/strict';
import { createStore } from '../store.js';

function memoryStorage() {
  const map = new Map();
  return {
    getItem: key => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => { map.set(key, String(value)); },
    removeItem: key => { map.delete(key); }
  };
}

test('demo lifecycle and real-payment guard', async () => {
  const store = createStore(memoryStorage());
  assert.throws(() => store.createPayment(100, false));

  const p = store.createPayment(12345, true);
  assert.equal(p.status, 'pending');
  assert.equal(p.demo, true);

  assert.equal(store.simulatePayment(p.id).status, 'review');
  assert.throws(() => store.confirmPayment(p.id, false));
  assert.equal(store.confirmPayment(p.id, true).status, 'paid');
  assert.throws(() => store.simulatePayment(p.id));
  assert.equal(store.listPayments()[0].status, 'paid');
});

test('real payment slip scan dedup, rescan, and cancel', async () => {
  const store = createStore(memoryStorage());
  assert.throws(() => store.saveConfig({ proxy: '123' }));
  assert.deepEqual(store.saveConfig({ proxy: '+66 81 234 5678' }), { proxy: '0812345678' });

  const first = store.createPayment(100, false);
  await assert.rejects(() => store.scanSlip(first.id, '000201PAYMENT'));
  await assert.rejects(() => store.scanSlip(first.id, 'PAYLENS-DEMO:12345'));
  assert.equal((await store.scanSlip(first.id, 'BANKSLIP123456789')).status, 'review');
  assert.equal(store.confirmPayment(first.id, true).status, 'paid');

  const second = store.createPayment(200, false);
  await assert.rejects(() => store.scanSlip(second.id, 'BANKSLIP123456789'));
  assert.equal((await store.scanSlip(second.id, 'BANKSLIP987654321')).status, 'review');
  assert.equal(store.rescanPayment(second.id).status, 'pending');
  assert.throws(() => store.rescanPayment(second.id));
  assert.deepEqual(store.cancelPayment(second.id), { ok: true });
  assert.throws(() => store.cancelPayment(second.id));
});

test('keeps only latest 100 payments', () => {
  const store = createStore(memoryStorage());
  for (let i = 1; i <= 105; i++) {
    store.createPayment(i * 100, true);
  }
  const payments = store.listPayments();
  assert.equal(payments.length, 100);
  assert.equal(payments[0].amount, 10500);
});
