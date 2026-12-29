<template>
  <div>
    <FormLabel
      :text="label"
      :hasError="hasError"
      :for="formControlName"
    />
    <div
      :class="[
        TailwindClassConfig.formInputWrapperClass,
        hasError ? TailwindClassConfig.formInputWrapperErrorClass : TailwindClassConfig.formInputWrapperActiveClass,
      ]"
    >
      <input
        :class="TailwindClassConfig.formInputClass"
        :id="formControlName"
        :value="inputValue"
        :type="type ?? 'text'"
        :placeholder="placeholder"
        :disabled="disabled"
        @input="handleInput(($event.target as HTMLInputElement).value)"
        @change="inputChange(($event.target as HTMLInputElement).value)"
      />
      <span
        v-if="suffix"
        class="text-gray-400"
        >{{ suffix }}</span
      >
    </div>
    <FormErrorMessage :errorMessage="errorMessage" />
  </div>
</template>

<script setup lang="ts">
import { type TypedSchema, useField } from 'vee-validate'

const props = defineProps<{
  label: string
  type?: FormInputType
  modelValue?: string
  formControlName: string
  fieldValidationSchema?: TypedSchema
  placeholder?: string
  suffix?: string
  disabled?: boolean
}>()

const emit = defineEmits<{
  (e: 'input', v: string): void
  (e: 'update:modelValue', v: string): void
}>()

const inputChange = (newValue: string) => {
  setValue(newValue)
  emit('input', newValue)
  emit('update:modelValue', newValue)
}

const debouncedInputChange = debounce(inputChange, 300)

// A pending change would set the value again once the field is removed, such as a deleted parameter of a scenario,
// and leave it in the values of the form.
onBeforeUnmount(debouncedInputChange.cancel)

// The value is stored at once, so that a submission right after typing validates what was typed:
// only the validation and the notifications are delayed while typing.
const handleInput = (newValue: string) => {
  setValue(newValue, false)
  debouncedInputChange(newValue)
}

const fieldValidationSchema = toRef(props, 'fieldValidationSchema')
const {
  value: inputValue,
  errorMessage,
  setValue,
} = useField<string>(() => props.formControlName, fieldValidationSchema, {
  initialValue: props.modelValue,
  validateOnValueUpdate: false,
})
const hasError = computed(() => !!errorMessage.value)
</script>
