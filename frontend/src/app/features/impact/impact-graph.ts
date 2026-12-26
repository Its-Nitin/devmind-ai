import {
  Component,
  DestroyRef,
  ElementRef,
  afterRenderEffect,
  computed,
  inject,
  input,
  output,
  signal,
  viewChild,
} from '@angular/core';
import { toElements } from './graph-elements';
import { GRAPH_RENDERER, RenderedGraph } from './graph-renderer';
import type { Graph, GraphNode } from './impact-api';
import { shortKey } from './report-view';

/**
 * The impact graph (FE-6, presentational): Cytoscape with the dagre layout, at most the API's 150 nodes (ADR-0014).
 * A canvas isn't accessible, so the same nodes are also listed as text, and every node (drawn or listed) emits
 * `openNode` to open its code.
 */
@Component({
  selector: 'dm-impact-graph',
  template: `
    @if (graph().truncated) {
      <p class="truncated" role="status">
        The graph is truncated: it shows the {{ graph().nodes.length }} nearest symbols, and the impact went further.
        The summary’s counts and the recommended tests cover all of it.
      </p>
    }
    @if (graph().nodes.length === 0) {
      <p class="empty">Nothing to draw: no Java symbol changed.</p>
    } @else {
      <ul class="legend" aria-label="Legend">
        <li><span class="swatch changed" aria-hidden="true"></span> changed (thick outline)</li>
        <li><span class="swatch test" aria-hidden="true"></span> test (double outline)</li>
        <li><span class="shape box" aria-hidden="true"></span> type</li>
        <li><span class="shape round" aria-hidden="true"></span> method or constructor</li>
        <li><span class="shape diamond" aria-hidden="true"></span> field</li>
        <li><span class="line solid" aria-hidden="true"></span> resolved by type</li>
        <li><span class="line dashed" aria-hidden="true"></span> matched by name</li>
        <li><span class="line dotted" aria-hidden="true"></span> heuristic</li>
        <li>Arrows point from a symbol to what it depends on: what it calls, references, overrides or extends.</li>
      </ul>
      <div
        #canvas
        class="canvas"
        role="img"
        [attr.aria-label]="'Impact graph of ' + graph().nodes.length + ' symbols; the list below has the same nodes.'"
      ></div>
      @if (failed()) {
        <p role="alert">The graph could not be drawn. The list below has the same symbols.</p>
      }
      <details>
        <summary>Symbols in the graph, as a list</summary>
        <ul class="nodes">
          @for (node of graph().nodes; track node.id) {
            <li>
              <button type="button" class="link" [title]="node.symbolKey" (click)="openNode.emit(node)">
                <code>{{ label(node) }}</code>
              </button>
              <span class="meta">{{ describe(node) }}</span>
            </li>
          }
        </ul>
      </details>
    }
  `,
  styles: `
    :host {
      display: grid;
      gap: 0.5rem;
    }
    .truncated {
      border-left: 0.35rem solid #b45309;
      background: #fffbeb;
      color: #111827;
      padding: 0.4rem 0.75rem;
      margin: 0;
    }
    .legend {
      list-style: none;
      display: flex;
      flex-wrap: wrap;
      gap: 0.35rem 1rem;
      padding: 0;
      margin: 0;
      font-size: 0.85rem;
    }
    .legend li {
      display: flex;
      align-items: center;
      gap: 0.3rem;
    }
    .swatch,
    .shape {
      display: inline-block;
      width: 1rem;
      height: 0.7rem;
      background: #f3f4f6;
      border: 1px solid #6b7280;
    }
    .swatch.changed {
      border: 3px solid #b45309;
    }
    .swatch.test {
      background: #dbeafe;
      border: 4px double #6b7280;
    }
    .shape.box {
      border-radius: 0.2rem;
    }
    .shape.round {
      border-radius: 50%;
    }
    .shape.diamond {
      width: 0.6rem;
      height: 0.6rem;
      transform: rotate(45deg);
    }
    .line {
      display: inline-block;
      width: 1.5rem;
      border-top: 2px solid #6b7280;
    }
    .line.dashed {
      border-top-style: dashed;
    }
    .line.dotted {
      border-top-style: dotted;
    }
    .canvas {
      height: 32rem;
      border: 1px solid var(--p-content-border-color, #ddd);
      border-radius: 0.25rem;
    }
    .nodes {
      columns: 2 24rem;
    }
    .link {
      background: none;
      border: none;
      padding: 0;
      color: var(--p-primary-color, #2563eb);
      text-decoration: underline;
      cursor: pointer;
      font: inherit;
    }
    .meta {
      margin-left: 0.4rem;
      font-size: 0.8rem;
      opacity: 0.75;
    }
  `,
})
export class ImpactGraph {
  readonly graph = input.required<Graph>();
  readonly openNode = output<GraphNode>();

  readonly #render = inject(GRAPH_RENDERER);
  private readonly canvas = viewChild<ElementRef<HTMLElement>>('canvas');
  readonly #elements = computed(() => toElements(this.graph()));
  readonly #byId = computed(() => new Map(this.graph().nodes.map((node) => [node.id, node])));
  #drawn: RenderedGraph | null = null;
  #generation = 0;

  protected readonly failed = signal(false);

  constructor() {
    afterRenderEffect(() => {
      const container = this.canvas()?.nativeElement;
      const elements = this.#elements();
      this.#clear();
      if (container === undefined) {
        return;
      }
      const generation = ++this.#generation;
      this.failed.set(false);
      this.#render(container, elements, (id) => {
        const node = this.#byId().get(id);
        if (node !== undefined) {
          this.openNode.emit(node);
        }
      }).then(
        (drawn) => {
          if (generation === this.#generation) {
            this.#drawn = drawn;
          } else {
            drawn.destroy(); // a newer graph replaced this one while it loaded
          }
        },
        () => {
          if (generation === this.#generation) {
            this.failed.set(true);
          }
        },
      );
    });
    inject(DestroyRef).onDestroy(() => {
      this.#generation++;
      this.#clear();
    });
  }

  protected label(node: GraphNode): string {
    return shortKey(node.symbolKey);
  }

  protected describe(node: GraphNode): string {
    const role =
      node.role === 'CHANGED'
        ? `changed (${node.changeType?.toLowerCase() ?? 'changed'})`
        : `depth ${String(node.depth)}`;
    return `${node.kind.toLowerCase()}${node.test ? ', test' : ''}, ${role}, ${node.side.toLowerCase()}`;
  }

  #clear(): void {
    this.#drawn?.destroy();
    this.#drawn = null;
  }
}
