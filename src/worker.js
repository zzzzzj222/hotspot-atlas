import { extractTopics } from './topics.mjs'

self.onmessage = ({ data: { token, items } }) => {
  try {
    self.postMessage({ token, tags: extractTopics(items) })
  } catch {
    self.postMessage({ token, error: true })
  }
}
