import { Routes } from '@angular/router';
import { ChatApi } from './chat-api';
import { ChatPage } from './chat-page';
import { ChatStore } from './chat-store';

/** Lazy-loaded under `/projects/:projectId/revisions/:sha/chat` (FE-9); the store is scoped to the page's route. */
export const chatRoutes: Routes = [
  { path: '', title: 'Ask · DevMind', providers: [ChatApi, ChatStore], component: ChatPage },
];
