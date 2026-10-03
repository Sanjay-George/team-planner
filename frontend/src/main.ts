import { createApp } from 'vue'
import { createPinia } from 'pinia'
import PrimeVue from 'primevue/config'
import ConfirmationService from 'primevue/confirmationservice'
import ToastService from 'primevue/toastservice'
import Tooltip from 'primevue/tooltip'
import '@fontsource-variable/inter'
import 'primeicons/primeicons.css'
import App from './App.vue'
import { router } from './router'
import { DARK_CLASS, PlannerPreset } from './theme'
import './style.css'

createApp(App)
  .use(createPinia())
  .use(router)
  .use(PrimeVue, { theme: { preset: PlannerPreset, options: { darkModeSelector: `.${DARK_CLASS}` } } })
  .use(ConfirmationService)
  .use(ToastService)
  .directive('tooltip', Tooltip)
  .mount('#app')
