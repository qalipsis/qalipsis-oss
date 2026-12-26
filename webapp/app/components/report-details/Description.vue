<template>
  <div class="mb-3">
    <FormInput
        form-control-name="description"
        label="Description"
        placeholder="Add the description about the report..."
        :model-value="presetDescription"
        @update:model-value="handleDescriptionValueChange"
    ></FormInput>
  </div>
</template>

<script setup lang="ts">
defineProps<{
  /**
   * The concatenated string of the preset campaign patterns
   */
  presetDescription?: string;
}>();

const emit = defineEmits<{
  /**
   * The change description event emitter.
   */
  (e: 'change', value: string): void
}>()

/**
 * Forwards the description as soon as the input publishes it: an additional delay would lose the text typed just
 * before the report is created or saved.
 *
 * @param value The value from the text input.
 */
const handleDescriptionValueChange = (value: string) => {
  emit('change', value ?? '');
}

</script>
