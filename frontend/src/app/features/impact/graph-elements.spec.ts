import { EdgeElement, NodeElement, lineStyle, nodeShape, toElements } from './graph-elements';
import type { Graph, GraphEdge, GraphNode } from './impact-api';

function node(id: string, overrides: Partial<GraphNode> = {}): GraphNode {
  return {
    id,
    symbolKey: id.slice(id.indexOf(':') + 1),
    kind: 'METHOD',
    path: 'src/main/java/com/x/A.java',
    startLine: 1,
    endLine: 2,
    side: 'HEAD',
    role: 'IMPACTED',
    depth: 1,
    test: false,
    changeType: null,
    ...overrides,
  };
}

function edge(source: string, target: string, provenance: GraphEdge['provenance'] = 'STATIC_RESOLVED'): GraphEdge {
  return { source, target, relation: 'CALLS', provenance };
}

describe('toElements', () => {
  const changed = node('HEAD:com.x.A#f(int)', { role: 'CHANGED', depth: 0, changeType: 'MODIFIED' });
  const caller = node('HEAD:com.x.B#g()');
  const test = node('HEAD:com.x.BTests#t()', { test: true, depth: 2 });

  it('maps every node with a short label, its shape and its classes', () => {
    const graph: Graph = { nodes: [changed, caller, test], edges: [], truncated: false };

    const nodes = toElements(graph) as NodeElement[];

    expect(nodes.map((n) => n.data.label)).toEqual(['A#f(int)', 'B#g()', 'BTests#t()']);
    expect(nodes.map((n) => n.classes)).toEqual(['changed', 'impacted', 'impacted test']);
    expect(nodes[0]?.data).toMatchObject({ id: changed.id, symbolKey: 'com.x.A#f(int)', shape: 'ellipse', depth: 0 });
  });

  it('styles edges by provenance', () => {
    const graph: Graph = {
      nodes: [changed, caller, test],
      edges: [
        edge(caller.id, changed.id, 'STATIC_RESOLVED'),
        edge(test.id, caller.id, 'STATIC_NAME_MATCH'),
        edge(test.id, changed.id, 'HEURISTIC'),
      ],
      truncated: false,
    };

    const edges = toElements(graph).filter((e): e is EdgeElement => e.group === 'edges');

    expect(edges.map((e) => e.data.lineStyle)).toEqual(['solid', 'dashed', 'dotted']);
    expect(edges[0]?.data).toMatchObject({ source: caller.id, target: changed.id, relation: 'CALLS' });
  });

  it('drops edges to nodes outside the graph and repeated edges', () => {
    const graph: Graph = {
      nodes: [changed, caller],
      edges: [edge(caller.id, changed.id), edge(caller.id, changed.id), edge('HEAD:com.x.Gone#h()', changed.id)],
      truncated: true,
    };

    const edges = toElements(graph).filter((e) => e.group === 'edges');

    expect(edges).toHaveLength(1);
  });

  it('gives an empty graph no elements', () => {
    expect(toElements({ nodes: [], edges: [], truncated: false })).toEqual([]);
  });
});

describe('nodeShape and lineStyle', () => {
  it('draws types as boxes, methods and constructors as ellipses, fields as diamonds', () => {
    expect(nodeShape('CLASS')).toBe('round-rectangle');
    expect(nodeShape('INTERFACE')).toBe('round-rectangle');
    expect(nodeShape('METHOD')).toBe('ellipse');
    expect(nodeShape('CONSTRUCTOR')).toBe('ellipse');
    expect(nodeShape('FIELD')).toBe('diamond');
  });

  it('draws inferred edges dotted, like heuristic ones', () => {
    expect(lineStyle('LLM_INFERRED')).toBe('dotted');
  });
});
