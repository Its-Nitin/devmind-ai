import { Component, DestroyRef, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AnswerView } from './answer-view';
import type { Citation } from './chat-api';
import { ChatStore } from './chat-store';
import { EvidencePanel } from './evidence-panel';

/** Questions longer than this are refused by the server (`ChatRequest.question`). */
export const MAX_QUESTION_LENGTH = 2000;

/**
 * Below this much waiting, the pending message says retrieval is running; after it, generation. The backend is
 * synchronous, so this is an estimate, and the page says so.
 */
export const RETRIEVAL_ESTIMATE_MS = 3000;

/**
 * `/projects/:projectId/revisions/:sha/chat`: ask questions about one revision. The conversation is on the left, the
 * evidence of the answer last opened on the right; clicking a citation shows exactly the cited lines.
 */
@Component({
  selector: 'dm-chat-page',
  imports: [FormsModule, RouterLink, AnswerView, EvidencePanel],
  template: `
    <nav class="crumbs" aria-label="Breadcrumb">
      <a [routerLink]="['/projects', projectId()]">Project</a>
      <span aria-hidden="true">/</span>
      <a [routerLink]="['/projects', projectId(), 'revisions', sha()]"
        ><code>{{ revision().slice(0, 7) }}</code></a
      >
      <span aria-hidden="true">/</span>
      <span>Ask</span>
    </nav>

    <div class="chat">
      <section class="conversation" aria-label="Conversation">
        <ol class="messages" aria-live="polite">
          @for (entry of store.messages(); track entry.id) {
            @switch (entry.kind) {
              @case ('question') {
                <li class="question">
                  <span class="who">You</span>
                  <p>{{ entry.text }}</p>
                </li>
              }
              @case ('answer') {
                <li class="answer">
                  <span class="who">DevMind</span>
                  <dm-answer-view
                    [answer]="entry.answer"
                    [activeId]="activeId()"
                    (openCitation)="
                      openCitation(
                        $event,
                        entry.answer.mode === 'ANSWERED' ? entry.answer.citations : entry.answer.evidence
                      )
                    "
                  />
                </li>
              }
              @case ('unavailable') {
                <li class="answer">
                  <span class="who">DevMind</span>
                  <div class="banner unavailable" role="alert">
                    <strong>The model is unavailable.</strong>
                    <span>{{ entry.detail }}</span>
                  </div>
                </li>
              }
              @case ('failed') {
                <li class="answer">
                  <span class="who">DevMind</span>
                  <p class="banner unavailable" role="alert">{{ entry.detail }}</p>
                </li>
              }
            }
          } @empty {
            <li class="empty">
              Ask about the code at this revision, e.g. “Where are owners loaded?”. Answers cite the exact lines they
              rest on.
            </li>
          }
          @if (store.pending()) {
            <li class="pending" role="status">
              {{ phase() }} ({{ elapsedSeconds() }} s)
              <span class="hint">Estimated: the server works in one step, and a local model can take minutes.</span>
            </li>
          }
        </ol>

        <form class="ask" (ngSubmit)="ask()">
          <label for="question">Question</label>
          <textarea
            id="question"
            name="question"
            rows="3"
            [maxlength]="maxLength"
            [disabled]="store.pending()"
            [(ngModel)]="question"
            (keydown.control.enter)="ask()"
          ></textarea>
          <div class="actions">
            <span class="count">{{ question().length }} / {{ maxLength }}</span>
            <button type="submit" [disabled]="store.pending() || question().trim() === ''">Ask</button>
          </div>
        </form>
      </section>

      <aside class="side">
        <dm-evidence-panel
          [items]="store.panel()"
          [open]="store.open()"
          [projectId]="projectId()"
          [sha]="revision()"
          (selectCitation)="openCitation($event, store.panel())"
        />
      </aside>
    </div>
  `,
  styles: `
    :host {
      display: grid;
      gap: 0.75rem;
    }
    .crumbs {
      display: flex;
      gap: 0.5rem;
      align-items: center;
    }
    .chat {
      display: grid;
      grid-template-columns: minmax(0, 3fr) minmax(18rem, 2fr);
      gap: 1rem;
    }
    .conversation {
      display: grid;
      grid-template-rows: 1fr auto;
      gap: 0.75rem;
      min-width: 0;
    }
    .messages {
      list-style: none;
      padding: 0;
      margin: 0;
      display: grid;
      align-content: start;
      gap: 1rem;
      max-height: 65vh;
      overflow: auto;
    }
    .who {
      font-size: 0.75rem;
      font-weight: 600;
      opacity: 0.7;
    }
    .question p {
      margin: 0.25rem 0 0;
      white-space: pre-wrap;
    }
    .empty,
    .hint,
    .count {
      opacity: 0.75;
      font-size: 0.85rem;
    }
    .pending {
      display: grid;
      gap: 0.25rem;
    }
    .banner {
      display: grid;
      gap: 0.25rem;
      padding: 0.5rem 0.75rem;
      border-radius: 4px;
      border-left: 4px solid #dc2626;
      background: #fef2f2;
      margin: 0.25rem 0 0;
    }
    .ask {
      display: grid;
      gap: 0.25rem;
    }
    textarea {
      font: inherit;
      resize: vertical;
    }
    .actions {
      display: flex;
      justify-content: space-between;
      align-items: center;
    }
    .side {
      min-width: 0;
    }
  `,
})
export class ChatPage {
  // Route parameters, bound by the router (withComponentInputBinding).
  readonly projectId = input.required<string>();
  readonly sha = input.required<string>();

  protected readonly store = inject(ChatStore);
  protected readonly maxLength = MAX_QUESTION_LENGTH;
  protected readonly question = signal('');
  readonly #now = signal(Date.now());

  /** The full SHA once an answer has resolved it, else the one in the URL. */
  protected readonly revision = computed(() => {
    for (const entry of [...this.store.messages()].reverse()) {
      if (entry.kind === 'answer') {
        return entry.revision;
      }
    }
    return this.sha();
  });
  protected readonly activeId = computed(() => this.store.open()?.citation.evidenceId ?? null);
  protected readonly elapsedSeconds = computed(() => {
    const since = this.store.pendingSince();
    return since === null ? 0 : Math.max(0, Math.floor((this.#now() - since) / 1000));
  });
  protected readonly phase = computed(() => {
    const since = this.store.pendingSince();
    return since !== null && this.#now() - since < RETRIEVAL_ESTIMATE_MS
      ? 'Retrieving evidence…'
      : 'Generating the answer…';
  });

  constructor() {
    effect(() => {
      const projectId = this.projectId();
      const sha = this.sha();
      untracked(() => {
        this.store.start(projectId, sha);
      });
    });
    const ticker = setInterval(() => {
      this.#now.set(Date.now());
    }, 1000);
    inject(DestroyRef).onDestroy(() => {
      clearInterval(ticker);
    });
  }

  protected ask(): void {
    const question = this.question();
    if (this.store.pending() || question.trim() === '') {
      return;
    }
    this.question.set('');
    void this.store.ask(question);
  }

  protected openCitation(citation: Citation, items: readonly Citation[]): void {
    void this.store.openCitation(citation, items);
  }
}
