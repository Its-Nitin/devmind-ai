import { InjectionToken } from '@angular/core';
import type { EventObject, LayoutOptions, NodeSingular } from 'cytoscape';
import type { EdgeElement, NodeElement } from './graph-elements';

/** A drawn graph; destroyed when its component goes away or the graph changes. */
export interface RenderedGraph {
  destroy(): void;
}

/** Draws `elements` into `container` and calls `onSelect` with a node's ID when it's clicked or tapped. */
export type GraphRenderer = (
  container: HTMLElement,
  elements: readonly (NodeElement | EdgeElement)[],
  onSelect: (nodeId: string) => void,
) => Promise<RenderedGraph>;

/**
 * Draws the impact graph. The default loads Cytoscape and the dagre layout on first use (ADR-0014), so they stay out
 * of every bundle but the report's graph; tests replace it, since jsdom has no canvas.
 */
export const GRAPH_RENDERER = new InjectionToken<GraphRenderer>('GRAPH_RENDERER', {
  providedIn: 'root',
  factory: () => renderWithCytoscape,
});

let dagreRegistered = false;

const renderWithCytoscape: GraphRenderer = async (container, elements, onSelect) => {
  const [{ default: cytoscape }, { default: dagre }] = await Promise.all([
    import('cytoscape'),
    import('cytoscape-dagre'),
  ]);
  if (!dagreRegistered) {
    cytoscape.use(dagre);
    dagreRegistered = true;
  }
  const cy = cytoscape({
    container,
    elements: elements.map((element) => ({ ...element, data: { ...element.data } })),
    // The layout reads changes from left to right: a changed symbol, then what uses it.
    layout: { name: 'dagre', rankDir: 'RL', nodeSep: 20, rankSep: 60 } as LayoutOptions,
    minZoom: 0.2,
    maxZoom: 2.5,
    style: [
      {
        selector: 'node',
        style: {
          label: 'data(label)',
          shape: 'data(shape)' as never,
          // Sized from the label (10px text is about 6px a character); Cytoscape deprecated `width: 'label'`.
          width: (node: NodeSingular) => String(node.data('label')).length * 6 + 16,
          height: 24,
          'font-size': '10px',
          'text-valign': 'center',
          'text-halign': 'center',
          'background-color': '#f3f4f6',
          'border-width': 1,
          'border-color': '#6b7280',
          color: '#111827',
        },
      },
      { selector: 'node.test', style: { 'background-color': '#dbeafe', 'border-style': 'double', 'border-width': 4 } },
      { selector: 'node.changed', style: { 'border-color': '#b45309', 'border-width': 3 } },
      { selector: 'node.changed.test', style: { 'border-width': 5 } },
      { selector: 'node:selected', style: { 'overlay-opacity': 0.15, 'overlay-color': '#2563eb' } },
      {
        selector: 'edge',
        style: {
          width: 1.5,
          'curve-style': 'bezier',
          'line-style': 'data(lineStyle)' as never,
          'line-color': '#6b7280',
          'target-arrow-shape': 'triangle',
          'target-arrow-color': '#6b7280',
          'arrow-scale': 0.8,
        },
      },
    ],
  });
  cy.on('tap', 'node', (event: EventObject) => {
    onSelect((event.target as NodeSingular).id());
  });
  return {
    destroy: () => {
      cy.destroy();
    },
  };
};
