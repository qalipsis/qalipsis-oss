<template>
  <div class="flex items-center">
    <input
      type="checkbox"
      :id="inputId"
      :aria-label="label ? undefined : ariaLabel"
      :class="[
        TailwindClassConfig.checkBoxClass,
        TailwindClassConfig.checkBoxMarkerClass,
        indeterminate ? TailwindClassConfig.checkBoxIndeterminateClass : '',
      ]"
      :checked="isChecked"
      :value="value"
      :disabled="disabled"
      @change="handleChange"
    />
    <label
      v-if="label"
      class="ml-2"
      :for="inputId"
      >{{ label }}</label
    >
  </div>
</template>

<script setup lang="ts">
export interface CheckboxProps {
  value: string
  modelValue: boolean | string | string[]
  disabled?: boolean
  label?: string
  /**
   * Accessible name of the checkbox when it has no visible label.
   */
  ariaLabel?: string
  trueValue?: boolean | string
  falseValue?: boolean | string
  indeterminate?: boolean
}

const props = withDefaults(defineProps<CheckboxProps>(), {
  trueValue: true,
  falseValue: false,
  disabled: false,
})

const emits = defineEmits<{
  (e: 'update:modelValue', v: boolean | string | string[]): void
}>()

const inputId = useId()

const isChecked = computed(() => {
  if (props.modelValue instanceof Array) {
    return props.modelValue.includes(props.value)
  }

  return props.modelValue === props.trueValue
})

const handleChange = (event: Event) => {
  let isChecked = (event.target as HTMLInputElement).checked

  if (props.modelValue instanceof Array) {
    let newValue = [...props.modelValue]

    if (isChecked) {
      newValue.push(props.value)
    } else {
      newValue.splice(newValue.indexOf(props.value), 1)
    }

    emits('update:modelValue', newValue)
  } else {
    emits('update:modelValue', isChecked ? props.trueValue : props.falseValue)
  }
}
</script>
