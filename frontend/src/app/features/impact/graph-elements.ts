import type { Graph, GraphNode, Provenance, SymbolKind } from './impact-api';
import { shortKey } from './report-view';

/** A Cytoscape node, with the fields the stylesheet and click handler read. */
export interface NodeElement {
  readonly group: 'nodes';
  readonly data: {
    readonly id: string;
    readonly label: string;
    readonly symbolKey: string;
    readonly shape: NodeShape;
    readonly role: GraphNode['role'];
    readonly test: boolean;
    readonly depth: number;
  };
  /** Space-separated Cytoscape classes: `changed`, `impacted`, `test`. */
  readonly classes: string;
}

/** A Cytoscape edge; `id` is unique per source, target and relation. */
export interface EdgeElement {
  readonly group: 'edges';
  readonly data: {
    readonly id: string;
    readonly source: string;
    readonly target: string;
    readonly relation: string;
    readonly provenance: Provenance;
    readonly lineStyle: LineStyle;
  };
}

export type NodeShape = 'round-rectangle' | 'ellipse' | 'diamond';
export type LineStyle = 'solid' | 'dashed' | 'dotted';

/** Types are boxes, methods and constructors ellipses, fields diamonds. */
export function nodeShape(kind: SymbolKind): NodeShape {
  switch (kind) {
    case 'METHOD':
    case 'CONSTRUCTOR':
      return 'ellipse';
    case 'FIELD':
      return 'diamond';
    default:
      return 'round-rectangle';
  }
}

/**
 * How sure the index is of an edge, as its line: solid = resolved by the type solver, dashed = matched by name, dotted
 * = heuristic (or inferred, which the index doesn't produce in v1).
 */
export function lineStyle(provenance: Provenance): LineStyle {
  switch (provenance) {
    case 'STATIC_RESOLVED':
      return 'solid';
    case 'STATIC_NAME_MATCH':
      return 'dashed';
    default:
      return 'dotted';
  }
}

/**
 * The API's graph as Cytoscape elements (a pure function, so it's tested without a canvas). Edges whose ends aren't
 * both nodes are dropped (the API already does this; a stray one would make Cytoscape throw), and so are repeats.
 */
export function toElements(graph: Graph): (NodeElement | EdgeElement)[] {
  const nodes = graph.nodes.map((node): NodeElement => ({
    group: 'nodes',
    data: {
      id: node.id,
      label: shortKey(node.symbolKey),
      symbolKey: node.symbolKey,
      shape: nodeShape(node.kind),
      role: node.role,
      test: node.test,
      depth: node.depth,
    },
    classes: [node.role === 'CHANGED' ? 'changed' : 'impacted', ...(node.test ? ['test'] : [])].join(' '),
  }));
  const ids = new Set(graph.nodes.map((node) => node.id));
  const edges = new Map<string, EdgeElement>();
  for (const edge of graph.edges) {
    const id = `${edge.source}|${edge.relation}|${edge.target}`;
    if (ids.has(edge.source) && ids.has(edge.target) && !edges.has(id)) {
      edges.set(id, {
        group: 'edges',
        data: {
          id,
          source: edge.source,
          target: edge.target,
          relation: edge.relation,
          provenance: edge.provenance,
          lineStyle: lineStyle(edge.provenance),
        },
      });
    }
  }
  return [...nodes, ...edges.values()];
}
