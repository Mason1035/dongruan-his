import { ref } from 'vue'

// One preference for the patient page and every dialog teleported to body.
export const largeText = ref(false)
if (location.pathname.replaceAll('/', '') === 'patient') {
  try {
    largeText.value = localStorage.getItem('care-size') === 'large'
  } catch {
    // A private browsing session may deny access.
  }
  document.documentElement.classList.toggle('care-large', largeText.value)
}

export function toggleText() {
  largeText.value = !largeText.value
  document.documentElement.classList.toggle('care-large', largeText.value)
  try {
    localStorage.setItem('care-size', largeText.value ? 'large' : 'normal')
  } catch {
    // Keep the current tab usable without storage.
  }
}
