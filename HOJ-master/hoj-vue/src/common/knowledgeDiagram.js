import { requestId } from './objective';

export const DIAGRAM_NODE_WIDTH = 168;
export const DIAGRAM_NODE_HEIGHT = 74;
export const DIAGRAM_NODE_LIMIT = 48;
export const DIAGRAM_EDGE_LIMIT = 96;

const inset = 18;
const columnSpace = DIAGRAM_NODE_WIDTH + 46;
const rowSpace = DIAGRAM_NODE_HEIGHT + 45;

export function diagramId() {
  return requestId().slice(4);
}

export function diagramNodeId() {
  return 'n' + diagramId().slice(0, 20);
}

export function diagramSnapshot(graph, anchorId = null) {
  return {
    id: graph.id,
    revision: graph.revision,
    title: graph.title,
    nodes: graph.nodes.map(({ id, label }) => ({ id, label })),
    edges: graph.edges.map(({ from, to, label }) => ({ from, to, label: label || '' })),
    anchorId,
  };
}

export function savedDiagram(graph, nodes, parent = null, mark = diagramId()) {
  return {
    kind: 'diagram',
    id: graph.id,
    revision: graph.revision,
    title: graph.title,
    nodes,
    edges: graph.edges,
    parent,
    mark,
  };
}

export function resolveScratchpadItems(items) {
  const scene = [];
  const diagrams = new Map();
  for (const item of items) {
    if (item.kind === 'diagram') {
      diagrams.set(item.id, scene.length);
      scene.push(item);
    } else if (item.kind === 'diagram-update') {
      const index = diagrams.get(item.id);
      if (index === undefined) continue;
      const graph = scene[index];
      const nodes = item.rename
        ? graph.nodes.map(node => node.id === item.rename.id ? { ...node, label: item.rename.label } : node)
        : [...graph.nodes, ...item.nodes];
      scene[index] = { ...graph, nodes, edges: [...graph.edges, ...item.edges], revision: item.revision, mark: item.mark };
    } else scene.push(item);
  }
  return scene;
}

export function diagramUpdate(graph, nodes = [], edges = [], rename = null, mark = diagramId()) {
  return { kind: 'diagram-update', id: graph.id, revision: graph.revision + 1, mark, nodes, edges, rename };
}

export function sheetItems(scene, sheet) {
  return scene.filter(item => item.kind === 'diagram'
    ? sheet ? item.id === sheet : !item.parent && !item.separate
    : (item.sheet || null) === sheet);
}

export function diagramBounds(nodes) {
  return nodes.reduce((bounds, node) => ({
    width: Math.max(bounds.width, node.x + DIAGRAM_NODE_WIDTH + inset),
    height: Math.max(bounds.height, node.y + DIAGRAM_NODE_HEIGHT + inset),
  }), { width: DIAGRAM_NODE_WIDTH + inset * 2, height: DIAGRAM_NODE_HEIGHT + inset * 2 });
}

export function layoutDiagram(nodes, edges, maxWidth, startY = inset, included = null) {
  const levels = new Map([[nodes[0].id, 0]]);
  const children = new Map();
  for (const edge of edges) {
    if (!children.has(edge.from)) children.set(edge.from, []);
    children.get(edge.from).push(edge.to);
  }
  const queue = [nodes[0].id];
  for (let index = 0; index < queue.length; index++) {
    const parent = queue[index];
    for (const child of children.get(parent) || []) {
      if (levels.has(child)) continue;
      levels.set(child, levels.get(parent) + 1);
      queue.push(child);
    }
  }
  const rows = new Map();
  for (const node of nodes) {
    if (included && !included.has(node.id)) continue;
    const level = levels.get(node.id) || 0;
    if (!rows.has(level)) rows.set(level, []);
    rows.get(level).push(node);
  }
  const columns = Math.max(1, Math.floor((maxWidth - 2 * inset + 46) / columnSpace));
  const width = Math.min(maxWidth, Math.min(columns, Math.max(1, ...Array.from(rows.values(), row => row.length)))
    * columnSpace - 46 + 2 * inset);
  const placed = [];
  let y = startY;
  for (const [, row] of Array.from(rows.entries()).sort((a, b) => a[0] - b[0])) {
    for (let i = 0; i < row.length; i += columns) {
      const group = row.slice(i, i + columns);
      const left = Math.max(inset, (width - (group.length * columnSpace - 46)) / 2);
      group.forEach((node, index) => placed.push({ ...node, x: left + index * columnSpace, y }));
      y += rowSpace;
    }
  }
  const byId = new Map(placed.map(node => [node.id, node]));
  return nodes.filter(node => byId.has(node.id)).map(node => byId.get(node.id));
}

export function scratchpadBottom(items) {
  let bottom = 0;
  for (const item of items) {
    if (item.kind === 'diagram') bottom = Math.max(bottom, diagramBounds(item.nodes).height);
    else if (item.kind === 'text' || item.kind === 'array') bottom = Math.max(bottom, item.y + (item.kind === 'array' ? 57 : 26));
    else if (item.points && item.kind !== 'eraser') {
      if (item.kind === 'circle' && item.points.length > 1) {
        const [center, edge] = item.points;
        bottom = Math.max(bottom, center.y + Math.hypot(edge.x - center.x, edge.y - center.y));
      } else {
        for (const point of item.points) bottom = Math.max(bottom, point.y + (item.width || 3));
      }
    }
  }
  return bottom;
}

export function diagramNodeAt(graph, point) {
  return graph.nodes.find(node => point.x >= node.x && point.x <= node.x + DIAGRAM_NODE_WIDTH
    && point.y >= node.y && point.y <= node.y + DIAGRAM_NODE_HEIGHT);
}

function fitLines(ctx, text, width) {
  const lines = [''];
  for (const letter of Array.from(text)) {
    const index = lines.length - 1;
    if (ctx.measureText(lines[index] + letter).width <= width) lines[index] += letter;
    else lines.push(letter);
  }
  return lines;
}

function edgePath(from, to, right) {
  const w = DIAGRAM_NODE_WIDTH;
  const h = DIAGRAM_NODE_HEIGHT;
  if (from.y === to.y) {
    const forward = from.x < to.x;
    const y = from.y + h / 2;
    const start = { x: from.x + (forward ? w : 0), y };
    const end = { x: to.x + (forward ? 0 : w), y };
    return { points: [start, end], label: { x: (start.x + end.x) / 2, y: from.y - 8 } };
  }
  if (Math.abs(from.y - to.y) > rowSpace + 1) {
    const start = { x: from.x + w, y: from.y + h / 2 };
    const end = { x: to.x + w, y: to.y + h / 2 };
    return { points: [start, { x: right, y: start.y }, { x: right, y: end.y }, end],
      label: { x: to.x + w / 2, y: to.y - 12 } };
  }
  const downward = from.y < to.y;
  const start = { x: from.x + w / 2, y: from.y + (downward ? h : 0) };
  const end = { x: to.x + w / 2, y: to.y + (downward ? 0 : h) };
  const y = (start.y + end.y) / 2;
  return { points: [start, { x: start.x, y }, { x: end.x, y }, end], label: { x: (start.x + end.x) / 2, y } };
}

export function drawKnowledgeDiagram(ctx, diagram, palette, selected = null, highlighted = []) {
  const nodes = new Map(diagram.nodes.map(node => [node.id, node]));
  const accents = new Set(highlighted);
  const right = diagramBounds(diagram.nodes).width - inset / 2;
  ctx.save();
  ctx.globalCompositeOperation = 'source-over';
  ctx.lineWidth = 1.6;
  ctx.strokeStyle = palette.accent;
  ctx.textAlign = 'center';
  ctx.textBaseline = 'middle';
  ctx.font = '12px sans-serif';
  for (const edge of diagram.edges) {
    const from = nodes.get(edge.from);
    const to = nodes.get(edge.to);
    if (!from || !to) continue;
    const { points, label } = edgePath(from, to, right);
    const end = points[points.length - 1], previous = points[points.length - 2];
    const angle = Math.atan2(end.y - previous.y, end.x - previous.x);
    ctx.beginPath();
    ctx.moveTo(points[0].x, points[0].y);
    for (const point of points.slice(1)) ctx.lineTo(point.x, point.y);
    ctx.moveTo(end.x - 7 * Math.cos(angle - .48), end.y - 7 * Math.sin(angle - .48));
    ctx.lineTo(end.x, end.y);
    ctx.lineTo(end.x - 7 * Math.cos(angle + .48), end.y - 7 * Math.sin(angle + .48));
    ctx.stroke();
    if (edge.label) {
      const labelWidth = Math.min(150, ctx.measureText(edge.label).width);
      ctx.fillStyle = palette.surface;
      ctx.fillRect(label.x - labelWidth / 2 - 4, label.y - 8, labelWidth + 8, 16);
      ctx.fillStyle = palette.text;
      ctx.fillText(edge.label, label.x, label.y, 150);
    }
  }
  ctx.font = '15px sans-serif';
  for (const node of diagram.nodes) {
    const emphasized = node.id === selected || accents.has(node.id);
    ctx.fillStyle = emphasized ? palette.soft : palette.surface;
    ctx.strokeStyle = emphasized ? palette.accent : palette.line;
    ctx.lineWidth = node.id === selected ? 2.5 : 1.4;
    ctx.fillRect(node.x, node.y, DIAGRAM_NODE_WIDTH, DIAGRAM_NODE_HEIGHT);
    ctx.strokeRect(node.x, node.y, DIAGRAM_NODE_WIDTH, DIAGRAM_NODE_HEIGHT);
    ctx.fillStyle = palette.text;
    const lines = fitLines(ctx, node.label, DIAGRAM_NODE_WIDTH - 18);
    const center = node.y + DIAGRAM_NODE_HEIGHT / 2 - (lines.length - 1) * 8;
    lines.forEach((line, index) => ctx.fillText(line, node.x + DIAGRAM_NODE_WIDTH / 2, center + index * 16));
  }
  ctx.restore();
}

export function diagramPalette(element) {
  const style = getComputedStyle(element);
  return {
    surface: style.getPropertyValue('--surface').trim() || 'white',
    soft: style.getPropertyValue('--soft').trim() || '#eef6fa',
    line: style.getPropertyValue('--line').trim() || '#b4cbd6',
    text: style.getPropertyValue('--text').trim() || style.color,
    accent: style.getPropertyValue('--accent').trim() || '#2577bc',
  };
}
