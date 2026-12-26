<template>
  <div
    class="flex items-center border border-solid h-10 rounded-md outline-none"
    :class="{ 'border-gray-200 dark:border-gray-400': active, 'border-transparent': !active }"
  >
    <input
      class="h-9 border-none outline-none transition-width duration-300 rounded-md bg-white dark:bg-gray-900"
      :class="collapsable ? (active ? 'w-40 px-2' : 'w-0 p-0') : 'w-full px-2'"
      type="text"
      :aria-label="placeholder"
      v-model="searchTerm"
      :placeholder="placeholder"
      @input="handleTextInputChange"
    />
    <button
      type="button"
      aria-label="Search"
      class="w-9 h-9 flex flex-shrink-0 items-center justify-center cursor-pointer"
      @click="handleSearchIconClick"
    >
      <BaseIcon
        icon="qls-icon-search"
        class="text-xl text-gray-500 dark:text-gray-100"
      />
    </button>
  </div>
</template>

<script setup lang="ts">
const props = defineProps<{
  placeholder: string
  collapsable?: boolean
}>()
const emit = defineEmits<{
  (e: 'search', v: string): void
}>()
const searchTerm = ref('')
const active = ref(!props.collapsable)

const debouncedSearch = debounce(() => {
  if (props.collapsable && !searchTerm.value) {
    active.value = false
  }

  emit('search', searchTerm.value)
}, 300)

const handleSearchIconClick = () => {
  if (active.value) {
    emit('search', searchTerm.value)
  } else {
    active.value = true
  }
}

const handleTextInputChange = () => {
  debouncedSearch()
}
</script>
