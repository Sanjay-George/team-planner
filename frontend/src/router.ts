import { createRouter, createWebHashHistory } from 'vue-router'
import HomeView from './views/HomeView.vue'
import ScenarioPage from './views/ScenarioPage.vue'

export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', component: HomeView },
    { path: '/scenarios/:id/:tab?', component: ScenarioPage, props: true },
  ],
})
