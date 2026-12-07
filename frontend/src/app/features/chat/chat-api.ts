import { HttpClient, HttpContext, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import type { components } from '../../core/api/schema';
import { LOCALLY_HANDLED_STATUSES } from '../../core/http/error-interceptor';

export type ChatRequest = components['schemas']['ChatRequest'];
export type ChatResponse = components['schemas']['ChatResponse'];
export type Citation = components['schemas']['CitationResponse'];
export type Claim = components['schemas']['ClaimResponse'];
export type AnswerMode = ChatResponse['mode'];
export type FileSlice = components['schemas']['FileSliceResponse'];

/**
 * The parts of an answer the UI renders. A live {@link ChatResponse} and a stored `AnswerResponse` both have them, so
 * history can reuse the same components.
 */
export type Answer = Pick<
  ChatResponse,
  | 'mode'
  | 'reason'
  | 'answer'
  | 'claims'
  | 'citations'
  | 'evidence'
  | 'uncertainties'
  | 'suggestedTests'
  | 'warnings'
  | 'diagnostics'
>;

/**
 * A model that timed out or failed answers 503 `model-unavailable` with the evidence it would have used. The chat shows
 * that inline, so the interceptor doesn't toast it.
 */
const MODEL_UNAVAILABLE = new HttpContext().set(LOCALLY_HANDLED_STATUSES, [503]);

/** The chat feature's endpoints (FE-8), typed from the contract (FE-7). */
@Injectable()
export class ChatApi {
  readonly #http = inject(HttpClient);

  /** Asks a question; synchronous on the server, so it may take minutes with a local model. */
  ask(projectId: string, request: ChatRequest): Promise<ChatResponse> {
    return firstValueFrom(
      this.#http.post<ChatResponse>(`/api/projects/${projectId}/chat`, request, { context: MODEL_UNAVAILABLE }),
    );
  }

  /** Lines `from`–`to` of a file in a revision. */
  readFile(projectId: string, sha: string, path: string, from: number, to: number): Promise<FileSlice> {
    const params = new HttpParams().set('path', path).set('from', from).set('to', to);
    return firstValueFrom(this.#http.get<FileSlice>(`/api/projects/${projectId}/revisions/${sha}/file`, { params }));
  }
}
