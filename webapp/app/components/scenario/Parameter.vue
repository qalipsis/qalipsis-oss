<template>
  <div class="mb-3">
    <FormInputSelect
      v-if="isDuration"
      :label="label"
      :form-input-control-name="`configuration[${index}].value`"
      :form-select-control-name="`configuration[${index}].unit`"
      :input-field-validation-schema="valueSchema"
      :input-placeholder="placeholder"
      :options="timeframeUnitOptions"
      :input-disabled="disabled"
      :select-disabled="disabled"
    />
    <FormInput
      v-else
      :label="label"
      :form-control-name="`configuration[${index}].value`"
      :field-validation-schema="valueSchema"
      :placeholder="placeholder"
      :disabled="disabled"
    />
    <p
      v-if="parameter.description"
      class="text-gray-500 dark:text-gray-400 text-sm pt-1"
    >
      {{ parameter.description }}
    </p>
  </div>
</template>

<script setup lang="ts">
import {toTypedSchema} from '@vee-validate/zod'
import * as zod from 'zod'

const props = defineProps<{
  index: number
  parameter: ScenarioParameterSummary
  disabled?: boolean
}>()

const label = computed(() => `${props.parameter.key} (${props.parameter.type})`)

// The durations are set like the ones of the stages: a number and a unit.
const isDuration = computed(() => props.parameter.type === ScenarioParameterTypeConstant.DURATION)
const timeframeUnitOptions = TimeframeHelper.getTimeframeUnitOptions()

const placeholder = computed(() =>
  props.parameter.defaultValue ? `Default: ${props.parameter.defaultValue}` : props.parameter.required ? 'Required' : '',
)

const valueSchema = computed(() =>
  toTypedSchema(
    zod
      .string()
      .optional()
      .superRefine((value, context) => {
        const text = value ?? ''
        const message = props.parameter.required && !text.trim()
          ? 'is required'
          : ScenarioParameterHelper.formatError(props.parameter.type, text)
        if (message) context.addIssue({ code: zod.ZodIssueCode.custom, message })
      }),
  ),
)
</script>
