import test from 'node:test';
import assert from 'node:assert/strict';
import { formatClp, formatDecimal } from './exactMoney.mjs';

test('precision beyond JS Number and fractional CLP never round', () => {
  assert.equal(formatClp('999999999999999.9999'), '$999.999.999.999.999,9999');
  assert.equal(formatClp('24.5678'), '$24,5678');
  assert.equal(formatClp('0.0001'), '$0,0001');
  assert.equal(formatClp('10000000000000000000.0000'), '$10.000.000.000.000.000.000');
  assert.equal(formatDecimal('0.0000'), '0');
  assert.equal(formatDecimal('1250.5000'), '1.250,5');
  assert.equal(formatClp(null), 'No disponible');
  assert.equal(formatClp(999999999999999.9999), 'No disponible');
  assert.equal(formatClp('1e15'), 'No disponible');
});
