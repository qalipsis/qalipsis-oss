<template>
  <div class="grid grid-cols-2 gap-2 mb-2">
    <div class="col-span-1">
      <FormInput
        label="Key"
        :form-control-name="`configuration[${index}].key`"
        :field-validation-schema="keySchema"
        :disabled="disabled"
      />
    </div>
    <div class="col-span-1">
      <div class="flex items-center">
        <div class="flex-grow">
          <FormInput
            label="Value"
            :form-control-name="`configuration[${index}].value`"
            :disabled="disabled"
          />
        </div>
        <button
          type="button"
          aria-label="Delete the parameter"
          v-if="!disabled"
          class="flex-shrink-0 flex items-center pt-8 px-2 cursor-pointer hover:text-primary-500 text-gray-600"
          @click="emit('remove')"
        >
          <BaseIcon
            class="text-xl"
            icon="qls-icon-delete"
          />
        </button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import {toTypedSchema} from '@vee-validate/zod'
import {useFieldArray} from 'vee-validate'
import * as zod from 'zod'

/**
 * Value of a parameter the scenario does not declare, set as a string with its key.
 */
const props = defineProps<{
  index: number
  scenario: ScenarioSummary
  disabled?: boolean
}>()

const emit = defineEmits<{
  /**
   * The parameter is deleted: the drawer removes it from the field array that holds the values of the form.
   */
  (e: 'remove'): void
}>()

const { fields } = useFieldArray<ConfigurationValueForm>('configuration')

const keySchema = toTypedSchema(
  zod
    .string()
    .optional()
    .superRefine((key, context) => {
      const keys = fields.value.map((field) => field.value.key ?? '')
      const message = ScenarioParameterHelper.additionalKeyError(props.scenario, key ?? '', keys)
      if (message) context.addIssue({ code: zod.ZodIssueCode.custom, message })
    }),
)
</script>
