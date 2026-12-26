import { Routes } from '@angular/router';
import { authGuard } from './core/auth/auth-guard';

/** Every feature is lazy-loaded; everything but the login page needs a session (FE-9). */
export const routes: Routes = [
  {
    path: 'login',
    title: 'Sign in · DevMind',
    loadComponent: () => import('./features/login/login-page').then((m) => m.LoginPage),
  },
  {
    path: 'projects',
    canActivate: [authGuard],
    loadChildren: () => import('./features/projects/projects.routes').then((m) => m.projectsRoutes),
  },
  {
    // Before the explorer's routes: 'projects/:projectId' would otherwise claim the prefix.
    path: 'projects/:projectId/revisions/:sha/chat',
    canActivate: [authGuard],
    loadChildren: () => import('./features/chat/chat.routes').then((m) => m.chatRoutes),
  },
  {
    path: 'projects/:projectId/analyses',
    canActivate: [authGuard],
    loadChildren: () => import('./features/impact/impact.routes').then((m) => m.impactRoutes),
  },
  {
    path: 'projects/:projectId',
    canActivate: [authGuard],
    loadChildren: () => import('./features/explorer/explorer.routes').then((m) => m.explorerRoutes),
  },
  { path: '', pathMatch: 'full', redirectTo: 'projects' },
  { path: '**', redirectTo: 'projects' },
];
