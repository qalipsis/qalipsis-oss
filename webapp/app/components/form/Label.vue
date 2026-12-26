<template>
  <div class="mb-2">
    <label
      class="font-medium text-base"
      :class="{
        'text-gray-700 dark:text-gray-300': !props.hasError,
        'text-red-700 dark:text-red-400': props.hasError,
      }"
      :id="props.id"
      :for="props.for"
      >{{ text }}</label
    >
  </div>
</template>

<script setup lang="ts">
const props = defineProps<{
  text: string
  hasError?: boolean
  /**
   * Identifier of the label, to reference it from the `aria-labelledby` of a control that is not a native input.
   */
  id?: string
  /**
   * Identifier of the native input the label names.
   */
  for?: string
}>()
</script>
