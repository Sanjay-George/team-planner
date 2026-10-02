import { createRouter, createWebHashHistory } from 'vue-router'
import ScenarioList from './views/ScenarioList.vue'
import ScenarioPage from './views/ScenarioPage.vue'

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', component: ScenarioList },
    { path: '/scenarios/:id/:tab?', component: ScenarioPage, props: true },
  ],
})
