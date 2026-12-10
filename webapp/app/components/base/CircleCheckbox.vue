<template>
  <button
    type="button"
    :aria-pressed="active"
    @click="handleBtnClick"
    :class="[active ? 'text-white bg-primary-500' : 'text-primary-900', TailwindClassConfig.circleCheckBoxBaseClass]"
  >
    <span>{{ text }}</span>
  </button>
</template>

<script setup lang="ts">
const props = defineProps<{
  text: string
  active: boolean
}>()
const emit = defineEmits<{
  (e: 'update:active', v: boolean): void
}>()

const handleBtnClick = () => {
  emit('update:active', !props.active)
}
</script>
