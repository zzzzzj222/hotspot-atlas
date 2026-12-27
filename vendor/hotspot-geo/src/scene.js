import { provide, ref, shallowRef } from 'vue'
import { globeTarget, storyLocation } from './locations.js'

// State belongs to one mounted map. Host navigation, networking and login live outside the scene.
export function useGeoScene({ places, dark = ref(false), tiles = ref(true), onCloseDetail }) {
  const globe = { target: shallowRef(null), dark, tiles, flyBack: null }
  provide(globeTarget, globe)
  const place = shallowRef(null)
  const detail = shallowRef(null)
  const focus = shallowRef(null)

  function focusStory(location) {
    focus.value = places.value.find(p => p.id === location?.id)
      || (location ? { ...location, count: 1 } : place.value)
  }

  function selectStory(item) {
    focusStory(storyLocation(item, places.value, place.value))
    detail.value = item
  }

  function closeDetail() {
    focus.value = place.value
    detail.value = null
    onCloseDetail?.()
  }

  function locate(item) {
    if (!item) return
    if (detail.value) closeDetail()
    place.value = focus.value = item
  }

  function closePlace() {
    focus.value = place.value = null
  }

  function dismissInspector() {
    if (detail.value && place.value) return closeDetail()
    const done = detail.value ? closeDetail : closePlace
    if (!globe.flyBack?.(done)) done()
  }

  return { place, detail, focus, locate, selectStory, focusStory, closeDetail, closePlace, dismissInspector }
}
