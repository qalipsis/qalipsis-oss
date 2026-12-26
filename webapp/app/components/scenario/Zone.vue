<template>
  <div class="grid grid-cols-3 gap-2 mb-2">
    <div class="col-span-2">
      <FormSelect
        label="Name"
        :form-control-name="`zones[${index}].name`"
        :options="availableZoneOptions"
        :disabled="disabled"
        :field-validation-schema="zoneSchema.name"
      />
    </div>
    <div class="col-span-1">
      <div class="flex items-center">
        <div class="flex-grow">
          <FormInput
            label="Share"
            suffix="%"
            :form-control-name="`zones[${index}].share`"
            :field-validation-schema="zoneSchema.share"
            :disabled="disabled"
          />
        </div>
        <button
          type="button"
          aria-label="Delete the zone"
          v-if="!disabled"
          class="flex-shrink-0 flex items-center pt-8 px-2 cursor-pointer hover:text-primary-500 text-gray-600"
          @click="handleDeleteBtnClick"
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

const props = defineProps<{
  index: number
  zoneOptions: FormMenuOption[]
  disabled?: boolean
  zoneForm?: ZoneForm
}>()

const { remove, fields } = useFieldArray<ZoneForm>('zones')

// A zone can only be used once in a scenario, hence the zones of the other rows are not proposed here.
const availableZoneOptions = computed<FormMenuOption[]>(() => {
  const zonesOfOtherRows = fields.value
      .filter((_, index) => index !== props.index)
      .map((field) => field.value.name)

  return props.zoneOptions.map((option) => ({
    ...option,
    disabled: option.disabled || zonesOfOtherRows.includes(option.value),
  }))
})

const zoneSchema = {
  name: toTypedSchema(
    zod
      .string()
      .nonempty('is required')
      .refine(
        (_) => {
          const selectedZoneNames = fields.value.map((v) => v.value.name)
          // The newly selected zone name should be unique.
          return selectedZoneNames.length === new Set(selectedZoneNames).size
        },
        {
          message: `You cannot have duplicated zones`,
        }
      )
  ),
  share: toTypedSchema(
    zod.coerce.number({ invalid_type_error: 'You must specify a number' }).min(1).max(100).nullable()
  ),
}

const handleDeleteBtnClick = () => {
  remove(props.index)
}
</script>
