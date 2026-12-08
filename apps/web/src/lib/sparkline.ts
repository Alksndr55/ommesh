/** Pure pointer-hit and bounds helpers for the readings Sparkline (#141). */

export const SPARK_W = 150;
export const SPARK_H = 38;
export const SPARK_PX = 4;
export const SPARK_PY = 5;

/**
 * Maps a pointer's `clientX` inside a sparkline bounding box to a valid sample index,
 * or `null` when the element has no measurable width or the coordinates are not finite.
 */
export function sparklineHoverIndex(clientX: number, boxLeft: number, boxWidth: number, count: number): number | null {
  if (!Number.isInteger(count) || count <= 0) return null;
  if (!Number.isFinite(clientX) || !Number.isFinite(boxLeft) || !Number.isFinite(boxWidth) || boxWidth <= 0) return null;
  if (count === 1) return 0;
  const fx = ((clientX - boxLeft) / boxWidth) * SPARK_W;
  const i = Math.round(((fx - SPARK_PX) / (SPARK_W - 2 * SPARK_PX)) * (count - 1));
  if (!Number.isFinite(i)) return null;
  return Math.max(0, Math.min(count - 1, i));
}

/**
 * Validates a stored hover index against the current sample list so shrinking or
 * reloading the series never reads past the end of `values`.
 */
export function validHoverIndex(hover: number | null, values: readonly number[]): number | null {
  if (hover === null || !Number.isInteger(hover) || hover < 0 || hover >= values.length) return null;
  const v = values[hover];
  return typeof v === "number" && Number.isFinite(v) ? hover : null;
}
