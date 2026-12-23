'use strict';

const EDGE_ZONES = Object.freeze({
  LEFT: { id: 'LEFT', label: 'Left' },
  TOP: { id: 'TOP', label: 'Top' },
  RIGHT: { id: 'RIGHT', label: 'Right' },
  BOTTOM: { id: 'BOTTOM', label: 'Bottom' },
  FLOATING_DOCK: { id: 'FLOATING_DOCK', label: 'Dock' },
  DESKTOP_WORKSPACE: { id: 'DESKTOP_WORKSPACE', label: 'Desktop' }
});

const EDGE_DIRECTIONS = Object.freeze({
  PHONE_TO_COMPUTER: { id: 'PHONE_TO_COMPUTER', label: 'Phone → PC' },
  COMPUTER_TO_PHONE: { id: 'COMPUTER_TO_PHONE', label: 'PC → Phone' }
});

const EDGE_METHODS = Object.freeze({
  EDGE_FLING: { id: 'EDGE_FLING', label: 'Edge Fling' },
  EDGE_RELEASE: { id: 'EDGE_RELEASE', label: 'Edge Release' },
  DOCK_DROP: { id: 'DOCK_DROP', label: 'Dock Drop' },
  WORKSPACE_DROP: { id: 'WORKSPACE_DROP', label: 'Workspace Drop' },
  CENTER_CANCEL: { id: 'CENTER_CANCEL', label: 'No Drop (Centered)' }
});

const EDGE_BAND = 0.22;
const MIN_FLING_DELTA = 0.18;
const MIN_INTENTIONAL_DELTA = 0.08;

const clamp01 = (v) => Math.max(0, Math.min(1, Number(v) || 0));

function isOnEdge(x, y) {
  return x <= EDGE_BAND || x >= 1 - EDGE_BAND || y <= EDGE_BAND || y >= 1 - EDGE_BAND;
}

function nearestEdge(x, y) {
  const dists = [
    { zone: EDGE_ZONES.LEFT, d: x },
    { zone: EDGE_ZONES.RIGHT, d: 1 - x },
    { zone: EDGE_ZONES.TOP, d: y },
    { zone: EDGE_ZONES.BOTTOM, d: 1 - y }
  ];
  dists.sort((a, b) => a.d - b.d);
  return dists[0].zone;
}

/**
 * Matches Android EdgeDropAutoDetector deterministically across desktop companions.
 */
function detectEdgeDrop(startNormX, startNormY, endNormX, endNormY) {
  const sx = clamp01(startNormX);
  const sy = clamp01(startNormY);
  const ex = clamp01(endNormX);
  const ey = clamp01(endNormY);
  const dx = ex - sx;
  const dy = ey - sy;
  const absDx = Math.abs(dx);
  const absDy = Math.abs(dy);
  const distance = Math.hypot(dx, dy);

  const startedAtEdge = isOnEdge(sx, sy);
  const endedNearCenter = ex >= 0.28 && ex <= 0.72 && ey >= 0.28 && ey <= 0.72;
  const direction = startedAtEdge && endedNearCenter && distance >= MIN_INTENTIONAL_DELTA
    ? EDGE_DIRECTIONS.COMPUTER_TO_PHONE
    : EDGE_DIRECTIONS.PHONE_TO_COMPUTER;

  if (distance < MIN_INTENTIONAL_DELTA && !isOnEdge(ex, ey)) {
    return {
      zone: null,
      direction: direction.id,
      method: EDGE_METHODS.CENTER_CANCEL.id,
      summary: 'Released near center — drag toward any edge, dock, or workspace to auto-detect.'
    };
  }

  if (distance >= MIN_FLING_DELTA && direction === EDGE_DIRECTIONS.PHONE_TO_COMPUTER) {
    const zone = absDx >= absDy
      ? (dx < 0 ? EDGE_ZONES.LEFT : EDGE_ZONES.RIGHT)
      : (dy < 0 ? EDGE_ZONES.TOP : EDGE_ZONES.BOTTOM);
    return {
      zone: zone.id,
      direction: direction.id,
      method: EDGE_METHODS.EDGE_FLING.id,
      summary: `Auto-detected: ${zone.label} edge · Edge Fling · ${direction.label}`
    };
  }

  if (direction === EDGE_DIRECTIONS.COMPUTER_TO_PHONE) {
    const origin = nearestEdge(sx, sy);
    return {
      zone: origin.id,
      direction: direction.id,
      method: EDGE_METHODS.EDGE_RELEASE.id,
      summary: `Auto-detected: From ${origin.label} edge · Pull-In · ${direction.label}`
    };
  }

  if (ey >= 0.68 && ex >= 0.25 && ex <= 0.75) {
    return {
      zone: EDGE_ZONES.FLOATING_DOCK.id,
      direction: direction.id,
      method: EDGE_METHODS.DOCK_DROP.id,
      summary: `Auto-detected: Floating Dock · Dock Drop · ${direction.label}`
    };
  }

  if (isOnEdge(ex, ey)) {
    const zone = nearestEdge(ex, ey);
    return {
      zone: zone.id,
      direction: direction.id,
      method: EDGE_METHODS.EDGE_RELEASE.id,
      summary: `Auto-detected: ${zone.label} edge · Edge Release · ${direction.label}`
    };
  }

  return {
    zone: EDGE_ZONES.DESKTOP_WORKSPACE.id,
    direction: direction.id,
    method: EDGE_METHODS.WORKSPACE_DROP.id,
    summary: `Auto-detected: Desktop Workspace · Workspace Drop · ${direction.label}`
  };
}

module.exports = { EDGE_ZONES, EDGE_DIRECTIONS, EDGE_METHODS, detectEdgeDrop };
