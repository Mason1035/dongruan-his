import type Icon from './Icon.vue'
declare module 'vue' {
  export interface GlobalComponents {
    I: typeof Icon
  }
}
