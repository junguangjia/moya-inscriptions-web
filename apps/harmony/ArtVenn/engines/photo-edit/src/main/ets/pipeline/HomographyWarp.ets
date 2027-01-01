import { NormalizedPoint, PerspectiveQuad } from '../model/PhotoEditRecipe';

/** 3x3 projective homography matrix in row-major order. */
export interface HomographyMatrix3x3 {
  readonly m: ReadonlyArray<number>; // length 9
}

export const IDENTITY_HOMOGRAPHY: HomographyMatrix3x3 = {
  m: [1, 0, 0, 0, 1, 0, 0, 0, 1]
};

/**
 * Verifies that 4 clockwise corners `[tl, tr, br, bl]` in Y-down normalized space
 * form a strictly convex, non-crossed quadrilateral with non-degenerate area.
 */
export function isConvexNonCrossedQuad(pts: ReadonlyArray<NormalizedPoint>): boolean {
  if (pts.length !== 4) {
    return false;
  }
  for (let i = 0; i < 4; i++) {
    const a = pts[i];
    const b = pts[(i + 1) % 4];
    const c = pts[(i + 2) % 4];
    if (
      !Number.isFinite(a.x) || !Number.isFinite(a.y) ||
      !Number.isFinite(b.x) || !Number.isFinite(b.y) ||
      !Number.isFinite(c.x) || !Number.isFinite(c.y)
    ) {
      return false;
    }
    const cross = (b.x - a.x) * (c.y - b.y) - (b.y - a.y) * (c.x - b.x);
    if (cross <= 1e-4) {
      return false;
    }
  }
  return true;
}

/**
 * Builds an effective 4-corner normalized source quadrilateral by combining
 * manual 4-point corner pins with vertical/horizontal keystone tilt degrees
 * (equivalent to HarmonyOS `Matrix4` / `drawing.Matrix.setPolyToPoly`).
 * Falls back safely to the unit square if any resulting quad is crossed/degenerate.
 */
export function buildEffectiveSourceQuad(quad: PerspectiveQuad): ReadonlyArray<NormalizedPoint> {
  const safeV = Number.isFinite(quad.verticalKeystoneDeg) ? quad.verticalKeystoneDeg : 0;
  const safeH = Number.isFinite(quad.horizontalKeystoneDeg) ? quad.horizontalKeystoneDeg : 0;
  const vFactor = Math.max(-0.35, Math.min(0.35, (safeV / 45.0) * 0.25));
  const hFactor = Math.max(-0.35, Math.min(0.35, (safeH / 45.0) * 0.25));

  const topInset = vFactor > 0 ? vFactor : 0;
  const botInset = vFactor < 0 ? -vFactor : 0;
  const leftInset = hFactor > 0 ? hFactor : 0;
  const rightInset = hFactor < 0 ? -hFactor : 0;

  const candidate: ReadonlyArray<NormalizedPoint> = [
    { x: Math.max(0, Math.min(0.95, quad.topLeft.x + topInset)), y: Math.max(0, Math.min(0.95, quad.topLeft.y + leftInset)) },
    { x: Math.max(0.05, Math.min(1, quad.topRight.x - topInset)), y: Math.max(0, Math.min(0.95, quad.topRight.y + rightInset)) },
    { x: Math.max(0.05, Math.min(1, quad.bottomRight.x - botInset)), y: Math.max(0.05, Math.min(1, quad.bottomRight.y - rightInset)) },
    { x: Math.max(0, Math.min(0.95, quad.bottomLeft.x + botInset)), y: Math.max(0.05, Math.min(1, quad.bottomLeft.y - leftInset)) }
  ];
  if (!isConvexNonCrossedQuad(candidate)) {
    return [
      { x: 0, y: 0 },
      { x: 1, y: 0 },
      { x: 1, y: 1 },
      { x: 0, y: 1 }
    ];
  }
  return candidate;
}

/**
 * Solves the 3x3 projective homography mapping the unit square
 * `(0,0),(1,0),(1,1),(0,1)` onto `srcQuad[0..3]` via 8x8 Gaussian elimination
 * with partial pivoting. Returns identity if the quad is degenerate.
 */
export function solveUnitSquareToQuadHomography(srcQuad: ReadonlyArray<NormalizedPoint>): HomographyMatrix3x3 {
  if (srcQuad.length !== 4) {
    return IDENTITY_HOMOGRAPHY;
  }
  const dstX: number[] = [0, 1, 1, 0];
  const dstY: number[] = [0, 0, 1, 1];

  const A: number[][] = [];
  const b: number[] = [];
  for (let i = 0; i < 4; i++) {
    const u = dstX[i];
    const v = dstY[i];
    const x = srcQuad[i].x;
    const y = srcQuad[i].y;
    A.push([u, v, 1, 0, 0, 0, -u * x, -v * x]);
    b.push(x);
    A.push([0, 0, 0, u, v, 1, -u * y, -v * y]);
    b.push(y);
  }

  // Gaussian elimination with partial pivoting
  const n = 8;
  for (let col = 0; col < n; col++) {
    let pivotRow = col;
    let maxVal = Math.abs(A[col][col]);
    for (let r = col + 1; r < n; r++) {
      const candidate = Math.abs(A[r][col]);
      if (candidate > maxVal) {
        maxVal = candidate;
        pivotRow = r;
      }
    }
    if (maxVal < 1e-10) {
      return IDENTITY_HOMOGRAPHY;
    }
    if (pivotRow !== col) {
      const tmpRow = A[col];
      A[col] = A[pivotRow];
      A[pivotRow] = tmpRow;
      const tmpB = b[col];
      b[col] = b[pivotRow];
      b[pivotRow] = tmpB;
    }
    const pivot = A[col][col];
    for (let r = col + 1; r < n; r++) {
      const factor = A[r][col] / pivot;
      if (Math.abs(factor) < 1e-15) {
        continue;
      }
      for (let c = col; c < n; c++) {
        A[r][c] -= factor * A[col][c];
      }
      b[r] -= factor * b[col];
    }
  }

  const h: number[] = [0, 0, 0, 0, 0, 0, 0, 0, 1];
  for (let r = n - 1; r >= 0; r--) {
    let sum = b[r];
    for (let c = r + 1; c < n; c++) {
      sum -= A[r][c] * h[c];
    }
    h[r] = sum / A[r][r];
  }

  return { m: h };
}

export function applyHomography(h: HomographyMatrix3x3, u: number, v: number): NormalizedPoint {
  const m = h.m;
  const w = m[6] * u + m[7] * v + m[8];
  if (Math.abs(w) < 1e-9) {
    return { x: u, y: v };
  }
  return {
    x: (m[0] * u + m[1] * v + m[2]) / w,
    y: (m[3] * u + m[4] * v + m[5]) / w
  };
}
