import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { problemOf, toUserFacingError } from '../../core/http/problem';
import { Answer, ChatApi, Citation, FileSlice } from './chat-api';

/** Lines shown above and below a cited range, so it reads in context. */
export const CONTEXT_LINES = 10;

/** One entry of the conversation as the page shows it. */
export type ChatEntry =
  | { readonly kind: 'question'; readonly id: number; readonly text: string }
  | { readonly kind: 'answer'; readonly id: number; readonly revision: string; readonly answer: Answer }
  | {
      readonly kind: 'unavailable';
      readonly id: number;
      readonly detail: string;
      readonly evidence: readonly Citation[];
    }
  | { readonly kind: 'failed'; readonly id: number; readonly detail: string };

/** The cited lines open in the evidence panel. */
export interface OpenEvidence {
  readonly citation: Citation;
  readonly slice: FileSlice | null;
  readonly loading: boolean;
  readonly failed: boolean;
}

/**
 * The chat's state (FE-3): the conversation so far, whether a question is in flight, and what the evidence panel
 * shows. Single-turn on the server (architecture §14): the conversation ID only groups the stored messages.
 */
@Injectable()
export class ChatStore {
  readonly #api = inject(ChatApi);

  readonly #messages = signal<readonly ChatEntry[]>([]);
  readonly #pending = signal(false);
  readonly #pendingSince = signal<number | null>(null);
  readonly #error = signal<string | null>(null);
  readonly #conversationId = signal<string | null>(null);
  readonly #panel = signal<readonly Citation[]>([]);
  readonly #open = signal<OpenEvidence | null>(null);
  #projectId = '';
  #sha = '';
  #nextId = 0;
  #sliceRequest = 0;

  readonly messages = this.#messages.asReadonly();
  readonly pending = this.#pending.asReadonly();
  /** `Date.now()` when the pending question was sent, for the elapsed-time display. */
  readonly pendingSince = this.#pendingSince.asReadonly();
  /** Why the last question got no answer, other than a model outage (that one is an entry with evidence). */
  readonly error = this.#error.asReadonly();
  readonly conversationId = this.#conversationId.asReadonly();
  /** The evidence the panel lists: the citations of the answer last opened, or the evidence shown instead of one. */
  readonly panel = this.#panel.asReadonly();
  readonly open = this.#open.asReadonly();

  /** Starts a new conversation about a revision. */
  start(projectId: string, sha: string): void {
    this.#projectId = projectId;
    this.#sha = sha;
    this.#messages.set([]);
    this.#pending.set(false);
    this.#pendingSince.set(null);
    this.#error.set(null);
    this.#conversationId.set(null);
    this.#panel.set([]);
    this.#open.set(null);
  }

  /** Asks `question`; ignored while another question is in flight or when it's blank. */
  async ask(question: string): Promise<void> {
    const text = question.trim();
    if (this.#pending() || text === '') {
      return;
    }
    this.#append({ kind: 'question', id: this.#nextId++, text });
    this.#pending.set(true);
    this.#pendingSince.set(Date.now());
    this.#error.set(null);
    try {
      const conversationId = this.#conversationId();
      const response = await this.#api.ask(this.#projectId, {
        question: text,
        revision: this.#sha,
        ...(conversationId === null ? {} : { conversationId }),
      });
      this.#conversationId.set(response.conversationId);
      this.#append({ kind: 'answer', id: this.#nextId++, revision: response.revision, answer: response });
      this.#showPanel(response.mode === 'ANSWERED' ? response.citations : response.evidence);
    } catch (error) {
      this.#fail(error);
    } finally {
      this.#pending.set(false);
      this.#pendingSince.set(null);
    }
  }

  /** Lists `items` in the evidence panel and opens `citation` there, with its lines in context. */
  async openCitation(citation: Citation, items: readonly Citation[]): Promise<void> {
    this.#panel.set(items.includes(citation) ? items : [citation, ...items]);
    const request = ++this.#sliceRequest;
    this.#open.set({ citation, slice: null, loading: true, failed: false });
    try {
      const slice = await this.#api.readFile(
        this.#projectId,
        this.#sha,
        citation.path,
        Math.max(1, citation.startLine - CONTEXT_LINES),
        citation.endLine + CONTEXT_LINES,
      );
      if (request === this.#sliceRequest) {
        this.#open.set({ citation, slice, loading: false, failed: false });
      }
    } catch {
      if (request === this.#sliceRequest) {
        this.#open.set({ citation, slice: null, loading: false, failed: true }); // toasted
      }
    }
  }

  #showPanel(items: readonly Citation[]): void {
    this.#panel.set(items);
    this.#open.set(null);
    this.#sliceRequest++;
  }

  #append(entry: ChatEntry): void {
    this.#messages.update((messages) => [...messages, entry]);
  }

  #fail(error: unknown): void {
    if (error instanceof HttpErrorResponse) {
      const problem = problemOf(error);
      if (problem?.code === 'model-unavailable') {
        const evidence = evidenceOf(error.error);
        this.#append({ kind: 'unavailable', id: this.#nextId++, detail: problem.detail, evidence });
        this.#showPanel(evidence);
        return;
      }
      const detail = toUserFacingError(error).detail;
      this.#error.set(detail);
      this.#append({ kind: 'failed', id: this.#nextId++, detail });
      return;
    }
    const detail = 'The question could not be answered.';
    this.#error.set(detail);
    this.#append({ kind: 'failed', id: this.#nextId++, detail });
  }
}

/** The `evidence` property of a `model-unavailable` problem; items without the citation shape are skipped. */
function evidenceOf(body: unknown): Citation[] {
  if (typeof body !== 'object' || body === null) {
    return [];
  }
  const evidence = (body as Record<string, unknown>)['evidence'];
  return Array.isArray(evidence) ? evidence.filter(isCitation) : [];
}

function isCitation(value: unknown): value is Citation {
  if (typeof value !== 'object' || value === null) {
    return false;
  }
  const item = value as Record<string, unknown>;
  return (
    typeof item['evidenceId'] === 'string' &&
    typeof item['path'] === 'string' &&
    typeof item['startLine'] === 'number' &&
    typeof item['endLine'] === 'number'
  );
}
