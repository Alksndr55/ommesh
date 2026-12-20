export const FOLLOW_FIX_MAX_AGE_MS = 30_000;
/** Small forward tolerance for GPS timestamps slightly ahead of wall-clock `Date.now()`. */
export const FOLLOW_FIX_MAX_FUTURE_MS = 5_000;

export type LocationSample = { lat: number; lon: number; accuracy: number; at: number };

/** A watch can leave a cached fix behind after sleep, timeout or a reconnect. */
export function freshPhoneFix(fix: LocationSample, now: number): boolean {
  if (!Number.isFinite(fix.at) || fix.at <= 0 || !Number.isFinite(now)) return false;
  const age = now - fix.at;
  return age >= -FOLLOW_FIX_MAX_FUTURE_MS && age <= FOLLOW_FIX_MAX_AGE_MS;
}

export function validPhoneFix(fix: LocationSample): boolean {
  return (
    Number.isFinite(fix.accuracy) &&
    fix.accuracy >= 0 &&
    Number.isFinite(fix.lat) &&
    Math.abs(fix.lat) <= 90 &&
    Number.isFinite(fix.lon) &&
    Math.abs(fix.lon) <= 180 &&
    (fix.lat !== 0 || fix.lon !== 0)
  );
}

/**
 * Interprets the radio's `gps` custom variable.
 * When MCEP/MCRS confirms the radio has no GPS hardware (`allowsGps === false`),
 * a stale `gps=1` value must not block following the phone (#198).
 * A missing `gps` key in an actual reply means no hardware GPS setting.
 * Do not turn an unfamiliar setting into permission to write.
 */
export function reportedRadioGps(vars: Record<string, string>, allowsGps = true): boolean | null {
  if (!allowsGps) return false;
  const value = vars["gps"];
  if (value === "1") return true;
  if (value === "0" || value === undefined) return false;
  return null;
}

export function canFollowRadio(
  gps: boolean | null | undefined,
  visible: boolean,
  allowsGps = true,
): boolean {
  return visible && (!allowsGps || gps === false);
}
