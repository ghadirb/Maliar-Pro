const test = require('node:test');
const assert = require('node:assert/strict');
const { TRIAL_DURATION_MS, startTrial } = require('./subscription-trial');

test('starts a seven-day trial once', () => {
  const record = { premiumUntil: 0 };
  const result = startTrial(record, 1000);
  assert.equal(result.started, true);
  assert.equal(record.trialStartedAt, 1000);
  assert.equal(record.trialUntil, 1000 + TRIAL_DURATION_MS);
});

test('does not restart or extend an existing trial', () => {
  const record = { premiumUntil: 0, trialStartedAt: 1000, trialUntil: 2000 };
  const result = startTrial(record, 1500);
  assert.equal(result.started, false);
  assert.equal(result.trialUsed, true);
  assert.equal(record.trialUntil, 2000);
});

test('does not offer a trial while a paid subscription is active', () => {
  const record = { premiumUntil: 5000 };
  const result = startTrial(record, 1000);
  assert.equal(result.started, false);
  assert.equal(result.alreadyPremium, true);
  assert.equal(record.trialStartedAt, undefined);
});

test('an expired trial cannot be restarted', () => {
  const record = { premiumUntil: 0, trialStartedAt: 1000, trialUntil: 2000 };
  const result = startTrial(record, 3000);
  assert.equal(result.started, false);
  assert.equal(result.trialUsed, true);
  assert.equal(record.trialUntil, 2000);
});
