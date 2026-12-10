export const columns = 24;
export const gap = 8;
const minWidth = 4;
const minHeight = 3;
const maxHeight = 48;
const maxRows = 240;

const baseCards = [
  { id: 'statement', x: 0, y: 0, w: 7, h: 12 },
  { id: 'editor', x: 7, y: 0, w: 9, h: 12 },
];

function validTile(tile) {
  return tile && [tile.x, tile.y, tile.w, tile.h].every(Number.isInteger)
    && tile.x >= 0 && tile.y >= 0 && tile.w >= minWidth && tile.h >= minHeight
    && tile.h <= maxHeight && tile.x + tile.w <= columns && tile.y + tile.h <= maxRows;
}

function intersects(a, b) {
  return a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
}

// Keep horizontal alignment and move only far enough down to clear occupied cells.
function fitBelow(tile, occupied) {
  let next = { ...tile };
  let collisions = occupied.filter(other => intersects(next, other));
  while (collisions.length) {
    next.y = Math.max(...collisions.map(other => other.y + other.h));
    collisions = occupied.filter(other => intersects(next, other));
  }
  return next;
}

export function restoreTiles(cards, stored, openTools) {
  const tiles = {};
  const placed = [];
  for (const card of [...baseCards, ...cards]) {
    const { id, x, y, w, h } = card;
    const value = stored && stored[id];
    const size = validTile(value) ? value : { x, y, w, h };
    const open = id === 'statement' || id === 'editor' || card.available !== false && openTools.includes(id);
    const position = { x: size.x, y: size.y, w: size.w, h: size.h };
    const tile = open ? fitBelow(position, placed) : position;
    if (!validTile(tile)) return restoreTiles(cards, null, openTools);
    tiles[id] = tile;
    if (open) placed.push(tile);
  }
  return tiles;
}

export function shiftTile(tile, dx, dy, resize) {
  const clamp = (value, low, high) => Math.min(high, Math.max(low, value));
  if (resize) {
    return { ...tile, w: clamp(tile.w + dx, minWidth, columns - tile.x),
      h: clamp(tile.h + dy, minHeight, Math.min(maxHeight, maxRows - tile.y)) };
  }
  return { ...tile, x: clamp(tile.x + dx, 0, columns - tile.w), y: clamp(tile.y + dy, 0, maxRows - tile.h) };
}

export function moveTile(tiles, id, moved, visible) {
  const placed = [moved];
  const next = { ...tiles, [id]: moved };
  for (const key of visible) {
    if (key === id) continue;
    const tile = fitBelow(tiles[key], placed);
    if (!validTile(tile)) return tiles;
    placed.push(tile);
    next[key] = tile;
  }
  return next;
}

export function reopenTile(tiles, id, visible) {
  const tile = fitBelow(tiles[id], visible.map(key => tiles[key]));
  return validTile(tile) ? { ...tiles, [id]: tile } : tiles;
}
