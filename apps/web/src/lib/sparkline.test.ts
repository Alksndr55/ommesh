import assert from "node:assert/strict";
import test from "node:test";
import { sparklineHoverIndex, validHoverIndex } from "./sparkline.js";

test("sparklineHoverIndex returns null when box width is zero or non-finite (#141)", () => {
  assert.equal(sparklineHoverIndex(50, 10, 0, 78), null);
  assert.equal(sparklineHoverIndex(50, 10, -5, 78), null);
  assert.equal(sparklineHoverIndex(50, 10, Number.NaN, 78), null);
  assert.equal(sparklineHoverIndex(Number.NaN, 10, 150, 78), null);
  assert.equal(sparklineHoverIndex(50, 10, 150, 0), null);
});

test("sparklineHoverIndex clamps pointer coordinates to valid indices", () => {
  assert.equal(sparklineHoverIndex(0, 10, 150, 10), 0);
  assert.equal(sparklineHoverIndex(10, 10, 150, 10), 0);
  assert.equal(sparklineHoverIndex(160, 10, 150, 10), 9);
  assert.equal(sparklineHoverIndex(999, 10, 150, 10), 9);
  assert.equal(sparklineHoverIndex(85, 10, 150, 1), 0);
});

test("validHoverIndex rejects stale out-of-range or NaN indices when series shrinks (#141)", () => {
  const series = [3.69, 3.52, 3.27];
  assert.equal(validHoverIndex(null, series), null);
  assert.equal(validHoverIndex(Number.NaN, series), null);
  assert.equal(validHoverIndex(-1, series), null);
  assert.equal(validHoverIndex(3, series), null);
  assert.equal(validHoverIndex(77, series), null);
  assert.equal(validHoverIndex(1.5, series), null);
  assert.equal(validHoverIndex(2, series), 2);
  assert.equal(validHoverIndex(1, [3.69, Number.NaN, 3.27]), null);
});
