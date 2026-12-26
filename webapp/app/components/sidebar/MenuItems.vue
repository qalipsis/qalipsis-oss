<template>
  <section>
    <NuxtLink
      to="/"
      aria-label="Home"
      class="flex items-center pl-3 h-28 cursor-pointer w-full"
      @mouseenter="hoveredMenuItemId = ''"
    >
      <div class="w-12 h-12 flex items-center pl-2">
        <BaseIcon
          icon="qls-icon-logo"
          class="text-4xl text-primary-500"
        />
      </div>
      <div
        v-if="!collapsed"
        class="px-3 text-2xl font-semibold"
      >
        QALIPSIS
      </div>
    </NuxtLink>
    <ul class="relative">
      <template v-for="menuItem in menuItems">
        <div
          class="absolute h-16 w-2 rounded-lg bg-primary-500 z-10"
          :class="{
            invisible: activeMenuItemId !== menuItem.id,
            visible: activeMenuItemId === menuItem.id,
          }"
        ></div>
        <BasePermission :permissions="menuItem.permissions">
          <li
            class="relative"
            @mouseenter="hoveredMenuItemId = menuItem.id"
            @focusin="hoveredMenuItemId = menuItem.id"
          >
            <component
              :is="menuItem.subMenuItems ? 'button' : NuxtLink"
              v-bind="entryAttributes(menuItem)"
              class="peer relative block w-full text-left hover:bg-primary-50 dark:hover:bg-gray-800"
              @click="menuItem.subMenuItems && (hoveredMenuItemId = menuItem.id)"
            >
              <div
                class="flex items-center h-16 cursor-pointer pl-4 hover:text-primary-500"
                :class="[activeMenuItemId === menuItem.id ? 'text-primary-500' : 'text-primary-900 dark:text-gray-100']"
              >
                <div class="flex items-center w-12 h-12 justify-center flex-shrink-0">
                  <BaseIcon
                    class="text-3xl"
                    :icon="menuItem.icon"
                  />
                </div>
                <div
                  v-if="!collapsed"
                  class="pl-3"
                >
                  {{ menuItem.text }}
                </div>
              </div>
            </component>
            <div
              v-if="collapsed && !menuItem.subMenuItems"
              class="hidden absolute top-2 h-12 peer-hover:flex items-center px-4 w-fit left-20 z-20 text-primary-50 bg-primary-950/80 shadow-xl rounded-lg"
            >
              {{ menuItem.text }}
            </div>
            <ul
              v-if="menuItem.subMenuItems"
              @mouseleave="hoveredMenuItemId = ''"
              class="absolute top-0 shadow-xl rounded-lg ml-1 bg-white dark:bg-gray-900 z-10"
              :class="{
                'left-60': !collapsed,
                'left-20': collapsed,
                invisible: hoveredMenuItemId !== menuItem.id,
                visible: hoveredMenuItemId === menuItem.id,
              }"
            >
              <template v-for="subMenuItem in menuItem.subMenuItems">
                <BasePermission :permissions="subMenuItem.permissions">
                  <li>
                    <NuxtLink
                      :to="`/${subMenuItem.path}`"
                      :aria-current="subMenuItem.id === activeSubMenuItemId ? 'page' : undefined"
                      class="h-14 flex items-center justify-center cursor-pointer rounded-lg px-4 hover:text-primary-500 hover:bg-primary-50 dark:hover:bg-gray-800"
                      :class="{
                        'bg-primary-50 text-primary-500 dark:bg-gray-800': subMenuItem.id === activeSubMenuItemId,
                      }"
                      @click="hoveredMenuItemId = ''"
                    >
                      <div class="min-w-32">
                        {{ subMenuItem.text }}
                      </div>
                    </NuxtLink>
                  </li>
                </BasePermission>
              </template>
            </ul>
          </li>
        </BasePermission>
      </template>
    </ul>
  </section>
</template>

<script setup lang="ts">
const route = useRoute()

const props = defineProps<{
  /**
   * The menu items to be displayed
   */
  menuItems: SidebarMenuItem[]

  /**
   * A flag to indicate if the sidebar is collapsed.
   */
  collapsed: boolean
}>()

const hoveredMenuItemId = ref('')

const isOnPage = (path: string) => route.fullPath.includes(path)

// Derived from the route, so that the active entry follows any navigation, not only the clicks in the menu.
const activeMenuItem = computed(() =>
  props.menuItems.find(
    (menuItem) => isOnPage(menuItem.path) || menuItem.subMenuItems?.some((subMenuItem) => isOnPage(subMenuItem.path)),
  ),
)
const activeMenuItemId = computed(() => activeMenuItem.value?.id ?? '')
const activeSubMenuItemId = computed(
  () => activeMenuItem.value?.subMenuItems?.find((subMenuItem) => isOnPage(subMenuItem.path))?.id ?? '',
)

const NuxtLink = resolveComponent('NuxtLink')

/**
 * Attributes of a menu entry: a link to its page, or a button opening its sub-menu.
 * The text is the accessible name when the sidebar is collapsed and only the icon is visible.
 */
const entryAttributes = (menuItem: SidebarMenuItem) => {
  const ariaLabel = props.collapsed ? menuItem.text : undefined
  return menuItem.subMenuItems
    ? {
        type: 'button',
        'aria-label': ariaLabel,
        'aria-haspopup': 'true',
        'aria-expanded': hoveredMenuItemId.value === menuItem.id,
      }
    : {
        to: `/${menuItem.path}`,
        'aria-label': ariaLabel,
        'aria-current': activeMenuItemId.value === menuItem.id ? 'page' : undefined,
      }
}
</script>
