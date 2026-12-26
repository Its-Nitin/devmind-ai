import { Routes } from '@angular/router';
import { AnalysisFormPage } from './analysis-form-page';
import { AnalysisFormStore } from './analysis-form-store';
import { ImpactApi } from './impact-api';
import { ReportPage } from './report-page';
import { ReportStore } from './report-store';

/**
 * Lazy-loaded under `/projects/:projectId/analyses` (FE-9). The report sits under its project so that its links can
 * open the explorer, whose routes need the project ID; each store is scoped to its page, so leaving stops polling.
 */
export const impactRoutes: Routes = [
  {
    path: '',
    providers: [ImpactApi],
    children: [
      { path: 'new', title: 'Analyze a change · DevMind', providers: [AnalysisFormStore], component: AnalysisFormPage },
      { path: ':analysisId', title: 'Analysis · DevMind', providers: [ReportStore], component: ReportPage },
    ],
  },
];
