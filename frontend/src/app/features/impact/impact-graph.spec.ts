import { TestBed } from '@angular/core/testing';
import type { EdgeElement, NodeElement } from './graph-elements';
import { GRAPH_RENDERER, GraphRenderer } from './graph-renderer';
import type { Graph, GraphNode } from './impact-api';
import { ImpactGraph } from './impact-graph';

function node(id: string, overrides: Partial<GraphNode> = {}): GraphNode {
  return {
    id,
    symbolKey: id.slice(id.indexOf(':') + 1),
    kind: 'METHOD',
    path: 'src/main/java/com/x/A.java',
    startLine: 10,
    endLine: 20,
    side: 'HEAD',
    role: 'IMPACTED',
    depth: 1,
    test: false,
    changeType: null,
    ...overrides,
  };
}

const CHANGED = node('HEAD:com.x.A#f()', { role: 'CHANGED', depth: 0, changeType: 'MODIFIED' });
const CALLER = node('HEAD:com.x.ATests#t()', { test: true });

describe('ImpactGraph', () => {
  let drawn: { elements: readonly (NodeElement | EdgeElement)[]; select: (id: string) => void }[];
  let destroyed: number;
  let fail: boolean;

  beforeEach(() => {
    drawn = [];
    destroyed = 0;
    fail = false;
    const renderer: GraphRenderer = (_container, elements, select) => {
      if (fail) {
        return Promise.reject(new Error('no canvas'));
      }
      drawn.push({ elements, select });
      return Promise.resolve({
        destroy: () => {
          destroyed++;
        },
      });
    };
    TestBed.configureTestingModule({ providers: [{ provide: GRAPH_RENDERER, useValue: renderer }] });
  });

  async function render(graph: Graph): Promise<{ element: HTMLElement; opened: GraphNode[]; destroy: () => void }> {
    const fixture = TestBed.createComponent(ImpactGraph);
    const opened: GraphNode[] = [];
    fixture.componentInstance.openNode.subscribe((n) => opened.push(n));
    fixture.componentRef.setInput('graph', graph);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    return {
      element: fixture.nativeElement as HTMLElement,
      opened,
      destroy: () => {
        fixture.destroy();
      },
    };
  }

  it('draws the graph elements and opens the code of a clicked node', async () => {
    const { opened } = await render({
      nodes: [CHANGED, CALLER],
      edges: [{ source: CALLER.id, target: CHANGED.id, relation: 'CALLS', provenance: 'STATIC_RESOLVED' }],
      truncated: false,
    });

    expect(drawn).toHaveLength(1);
    expect(drawn[0]?.elements).toHaveLength(3);
    drawn[0]?.select(CALLER.id);
    drawn[0]?.select('HEAD:unknown');
    expect(opened).toEqual([CALLER]);
  });

  it('shows the truncation notice only when the graph was cut', async () => {
    const cut = await render({ nodes: [CHANGED], edges: [], truncated: true });
    expect(cut.element.querySelector('.truncated')?.textContent).toContain('truncated');

    const whole = await render({ nodes: [CHANGED], edges: [], truncated: false });
    expect(whole.element.querySelector('.truncated')).toBeNull();
  });

  it('lists the nodes as text with buttons that open their code', async () => {
    const { element, opened } = await render({ nodes: [CHANGED, CALLER], edges: [], truncated: false });

    const items = [...element.querySelectorAll('.nodes li')].map(
      (li) =>
        `${li.querySelector('button')?.textContent.trim() ?? ''} | ${li.querySelector('.meta')?.textContent.trim() ?? ''}`,
    );
    expect(items).toEqual(['A#f() | method, changed (modified), head', 'ATests#t() | method, test, depth 1, head']);
    element.querySelector<HTMLButtonElement>('.nodes button')?.click();
    expect(opened).toEqual([CHANGED]);
  });

  it('has a legend for shapes, outlines and edge provenance', async () => {
    const { element } = await render({ nodes: [CHANGED], edges: [], truncated: false });

    const legend = element.querySelector('.legend')?.textContent ?? '';
    expect(legend).toContain('resolved by type');
    expect(legend).toContain('matched by name');
    expect(legend).toContain('heuristic');
    expect(legend).toContain('test');
  });

  it('draws nothing for an empty graph and says why', async () => {
    const { element } = await render({ nodes: [], edges: [], truncated: false });

    expect(drawn).toHaveLength(0);
    expect(element.querySelector('.empty')?.textContent).toContain('Nothing to draw');
  });

  it('says so when the graph cannot be drawn, and keeps the list', async () => {
    fail = true;

    const { element } = await render({ nodes: [CHANGED], edges: [], truncated: false });

    expect(element.querySelector('[role="alert"]')?.textContent).toContain('could not be drawn');
    expect(element.querySelectorAll('.nodes li')).toHaveLength(1);
  });

  it('destroys the drawing with the component', async () => {
    const { destroy } = await render({ nodes: [CHANGED], edges: [], truncated: false });

    destroy();

    expect(destroyed).toBe(1);
  });
});
