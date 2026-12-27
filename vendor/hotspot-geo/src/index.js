import { createApp } from 'vue'
import HotspotExplorer from './HotspotExplorer.vue'
import { createGeoClient } from './client.js'

export { createGeoClient }

const mounted = new WeakSet()

export function mountHotspotGeo(element, options = {}) {
  if (element?.nodeType !== 1 || mounted.has(element)) throw new TypeError('需要一个可独立挂载的 DOM 元素')
  const client = options.client ?? createGeoClient(options.apiBase)
  if (typeof client.locations !== 'function' || typeof client.stories !== 'function') {
    throw new TypeError('client 需提供 locations 和 stories 方法')
  }
  const { theme, tiles, filters, onPlace, onStory } = options
  const app = createApp(HotspotExplorer, { client, theme, tiles, filters, onPlace, onStory })
  const panel = app.mount(element)
  mounted.add(element)
  let active = true
  return {
    refresh: () => active && panel.refresh(),
    locate: id => active && panel.locate(id),
    showStory: story => active && panel.showStory(story),
    setTheme: value => active && panel.setTheme(value),
    pause: (paused = true) => active && panel.pause(paused),
    destroy() {
      if (!active) return
      active = false
      mounted.delete(element)
      app.unmount()
    }
  }
}
