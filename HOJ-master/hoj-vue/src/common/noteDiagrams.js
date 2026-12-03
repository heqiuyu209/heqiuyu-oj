const linkPattern = /^ {0,3}\[知识图\]\(#hoj-diagram-([0-9a-f]{32})\)[ \t]*$/;
const fencePattern = /^ {0,3}([\x60]{3,}|~{3,})(.*)$/;

export function noteDiagramLink(id) {
  return '[知识图](#hoj-diagram-' + id + ')';
}

export function noteDiagramReferences(markdown) {
  const references = [];
  let fence = null;
  markdown.split('\n').forEach((line, index) => {
    const boundary = fencePattern.exec(line);
    if (fence) {
      if (boundary && boundary[1][0] === fence[0] && boundary[1].length >= fence.length && !boundary[2].trim()) fence = null;
      return;
    }
    if (boundary) {
      fence = boundary[1];
      return;
    }
    const reference = linkPattern.exec(line);
    if (reference) references.push({ line: index, id: reference[1] });
  });
  return references;
}

export function noteDiagramInsertion(markdown, line, id) {
  const lines = markdown.split('\n');
  const last = lines.length - 1;
  const position = line == null ? last : Math.max(0, Math.min(line, last));
  const before = lines.slice(0, position + 1).join('\n');
  const after = markdown.slice(before.length);
  const next = before + (before ? '\n\n' : '') + noteDiagramLink(id) + (after ? '\n' + after : '');
  if (!noteDiagramReferences(next).some(reference => reference.id === id)) {
    throw new Error('请把光标移到代码块外再插入知识图。');
  }
  return next;
}

export function readNoteDocument(value) {
  const prior = value && typeof value === 'object' && !Array.isArray(value) ? value : {};
  const diagrams = Array.isArray(prior.diagrams) ? prior.diagrams.filter(graph => graph && /^[0-9a-f]{32}$/.test(graph.id)
    && typeof graph.title === 'string' && Array.isArray(graph.nodes) && graph.nodes.length && Array.isArray(graph.edges)) : [];
  const notes = typeof value === 'string' ? value : typeof prior.notes === 'string' ? prior.notes : '';
  return { ...prior, notes, diagrams };
}
