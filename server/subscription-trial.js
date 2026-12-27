const TRIAL_DURATION_MS = 7 * 24 * 60 * 60 * 1000;

/** Mutates and returns a device record only when a first trial can be started. */
function startTrial(record, now = Date.now()) {
  const current = record || { premiumUntil: 0 };
  if (Number(current.premiumUntil || 0) > now) {
    return { started: false, alreadyPremium: true, trialUsed: !!current.trialStartedAt,
      trialUntil: Number(current.trialUntil || 0), premiumUntil: Number(current.premiumUntil || 0) };
  }
  if (current.trialStartedAt) {
    return { started: false, trialUsed: true, trialUntil: Number(current.trialUntil || 0),
      premiumUntil: Number(current.premiumUntil || 0) };
  }
  current.trialStartedAt = now;
  current.trialUntil = now + TRIAL_DURATION_MS;
  return { started: true, trialUsed: true, trialUntil: current.trialUntil,
    premiumUntil: Number(current.premiumUntil || 0), isPremium: true };
}

module.exports = { TRIAL_DURATION_MS, startTrial };
