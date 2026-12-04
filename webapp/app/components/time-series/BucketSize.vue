<template>
  <p
    v-if="label"
    class="text-xs text-gray-500 dark:text-gray-400"
  >
    Time-buckets of {{ label }}
  </p>
</template>

<script setup lang="ts">
/**
 * Shows the size of the time-buckets the Head applied to a time-series aggregation, when it is known.
 */
const props = defineProps<{
  appliedWindow?: AppliedTimeWindow
}>()

const label = computed(() =>
  props.appliedWindow ? TimeframeHelper.toTimeframeLabel(props.appliedWindow.timeframe) : undefined,
)
</script>
