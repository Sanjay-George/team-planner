import { createRouter, createWebHashHistory } from 'vue-router'
import HomeView from './views/HomeView.vue'
import ScenarioPage from './views/ScenarioPage.vue'
import { planPath } from './lib/routes'

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', component: HomeView },
    // Old bookmarks: the Timeline tab is now Plan, the Scenario tab is now Compare.
    { path: '/scenarios/:id/timeline', redirect: to => planPath(to.params.id as string, 'base', 'plan') },
    { path: '/scenarios/:id/scenario', redirect: to => planPath(to.params.id as string, 'compare', 'input') },
    // One record for all four screens, so switching between them keeps the page (and a running plan) alive.
    {
      path: '/scenarios/:id/:mode(compare)?/:section(plan)?',
      component: ScenarioPage,
      props: to => ({
        id: to.params.id,
        mode: to.params.mode ? 'compare' : 'base',
        section: to.params.section ? 'plan' : 'input',
      }),
    },
  ],
})
