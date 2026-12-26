/*
 * QALIPSIS
 * Copyright (C) 2025 AERIS IT Solutions GmbH
 *
 * This program is dual-licensed: you may use, modify and distribute it under the terms of either
 *
 *   1. the GNU Affero General Public License as published by the Free Software Foundation,
 *      either version 3 of the License, or (at your option) any later version; or
 *   2. a commercial license agreement concluded with AERIS IT Solutions GmbH.
 *
 * Under the GNU Affero General Public License, this program is distributed in the hope that it
 * will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 * For the commercial license, see LICENSE-COMMERCIAL.md at the root of the repository.
 *
 */

/**
 * Handles the code of a page that cannot be loaded when navigating to it.
 *
 * Without network, the current page is kept, the user is told, and the navigation is retried once the network is
 * back. With network, the code changed with a new deployment: the application is reloaded at the target page.
 * In both cases, the rejected navigation is not reported as an uncaught error.
 */
export default defineNuxtPlugin((nuxtApp) => {
  const router = useRouter()
  const baseURL = useRuntimeConfig().app.baseURL.replace(/\/$/, '')
  const chunkErrors = new Set<unknown>()
  let pendingPath: string | undefined

  router.beforeEach(() => {
    chunkErrors.clear()
  })

  nuxtApp.hook('app:chunkError', ({ error }) => {
    chunkErrors.add(error)
  })

    // The navigations started from the code are not awaited with a catch: their rejection for a chunk error, already
    // handled below, would otherwise be reported as an uncaught error.
    window.addEventListener('unhandledrejection', (event) => {
        if (chunkErrors.has(event.reason)) {
            event.preventDefault()
        }
    })

  window.addEventListener('online', () => {
    const path = pendingPath
    pendingPath = undefined
    if (path) {
      router.push(path)
    }
  })

  router.onError((error, to) => {
    if (!chunkErrors.has(error)) return

    if (navigator.onLine) {
      reloadNuxtApp({ path: `${baseURL}${to.fullPath}`, persistState: true })
    } else {
      pendingPath = to.fullPath
      useToastStore().error({
        text: 'The network is unavailable: the page will open as soon as the connection is back.',
      })
    }
  })
})
