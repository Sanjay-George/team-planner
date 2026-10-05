import { createRouter, createWebHashHistory } from 'vue-router'
import HomeView from './views/HomeView.vue'
import ScenarioPage from './views/ScenarioPage.vue'
import { planPath } from './lib/routes'

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', component: HomeView },
    // Old bookmarks: the Timeline tab is now Schedule, and the one scenario (Scenario, then Compare) is scenario 1.
    { path: '/scenarios/:id/timeline', redirect: to => planPath(to.params.id as string, 'base', 'plan') },
    { path: '/scenarios/:id/scenario', redirect: to => planPath(to.params.id as string, 1, 'input') },
    { path: '/scenarios/:id/compare/:section(plan)?', redirect: to => planPath(to.params.id as string, 1, to.params.section ? 'plan' : 'input') },
    // One record for every screen, so switching between them keeps the page (and a running plan) alive.
    {
      path: '/scenarios/:id/:view(overview|[1-5])?/:section(plan)?',
      component: ScenarioPage,
      props: to => ({
        id: to.params.id,
        view: !to.params.view ? 'base' : to.params.view === 'overview' ? 'overview' : Number(to.params.view),
        section: to.params.section ? 'plan' : 'input',
      }),
    },
  ],
})
