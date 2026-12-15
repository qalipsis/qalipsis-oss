<template>
  <table
    class="w-full text-sm border-collapse table-fixed"
    data-testid="scenario-meter-table"
  >
    <colgroup>
      <col class="w-[32%]"/>
      <col class="w-[12%]"/>
      <col class="w-[10%]"/>
      <col class="w-[15%]"/>
      <col class="w-[13%]"/>
      <col class="w-[18%]"/>
    </colgroup>
    <thead>
    <tr :class="headRowCls">
      <th class="text-left px-2 py-1.5 text-gray-600 dark:text-gray-300 font-medium text-xs">Name</th>
      <th class="text-left px-2 py-1.5 text-gray-600 dark:text-gray-300 font-medium text-xs">Type</th>
      <th class="text-right px-2 py-1.5 text-gray-600 dark:text-gray-300 font-medium text-xs">Count</th>
      <th class="text-right px-2 py-1.5 text-gray-600 dark:text-gray-300 font-medium text-xs">Value / Mean</th>
      <th class="text-right px-2 py-1.5 text-gray-600 dark:text-gray-300 font-medium text-xs">Max</th>
      <th class="text-right px-2 py-1.5 text-gray-600 dark:text-gray-300 font-medium text-xs">Percentiles</th>
    </tr>
    </thead>
    <tbody>
    <template v-for="group in meterGroups" :key="group.key">
    <tr
        v-for="(meter, index) in group.meters"
        :key="meterKey(meter)"
        :class="[groupBorderCls(group.showName, index), 'align-bottom']"
    >
      <td class="px-2 py-1.5">
        <template v-if="index === 0">
          <span v-if="group.showName" class="text-gray-800 dark:text-gray-200 font-mono text-xs">{{ meter.name }}</span>
          <div v-if="filteredTags(meter).length > 0" :class="group.showName ? 'mt-0.5' : ''">
            <div
                v-for="[k, v] in filteredTags(meter)"
                :key="k"
                class="font-mono text-xs text-gray-400 dark:text-gray-500"
            >{{ k }}={{ v }}
            </div>
          </div>
        </template>
        <div v-if="zoneOf(meter)" class="font-mono text-xs text-gray-500 dark:text-gray-400">
          {{ ZONE_TAG_KEY }}={{ zoneOf(meter) }}
        </div>
      </td>
      <td class="px-2 py-1.5">
          <span
              class="px-1.5 py-0.5 rounded bg-gray-100 dark:bg-gray-700 text-gray-600 dark:text-gray-300 text-xs font-mono">
            {{ meter.type ?? '—' }}
          </span>
      </td>
      <td class="px-2 py-1.5 text-right text-gray-600 dark:text-gray-400">{{ meter.count ?? '—' }}</td>
      <td class="px-2 py-1.5 text-right text-gray-600 dark:text-gray-400">{{ meterValueOrMean(meter) }}</td>
      <td class="px-2 py-1.5 text-right text-gray-600 dark:text-gray-400">{{ meterMax(meter) }}</td>
      <td class="px-2 py-1.5 text-right">
        <template v-if="filteredPercentiles(meter).length > 0">
          <div v-for="[k, v] in filteredPercentiles(meter)" :key="k" class="font-mono text-xs leading-tight">
            <span class="text-gray-400 dark:text-gray-500">{{ k }}:&nbsp;</span>
            <span class="text-gray-600 dark:text-gray-400"> {{ v }}</span>
          </div>
        </template>
        <span v-else class="text-gray-600 dark:text-gray-400">—</span>
      </td>
    </tr>
    </template>
    </tbody>
  </table>
</template>

<script setup lang="ts">
const props = defineProps<{
  meters: TimeSeriesMeter[]
  variant?: 'default' | 'nested'
}>()

/**
 * List of meter tags, for which the values should not be displayed.
 */
const EXCLUDED_TAG_KEYS = new Set(['scope', 'step', 'dag', 'previous-step'])

/**
 * Tag of the zone where a meter was recorded, absent when the campaign runs without zone.
 */
const ZONE_TAG_KEY = 'zone'

const zoneOf = (meter: TimeSeriesMeter): string | undefined => meter.tags?.[ZONE_TAG_KEY]

/**
 * Displayed tags of the meter, except the zone, which is displayed apart.
 */
const filteredTags = (meter: TimeSeriesMeter): [string, string][] =>
    meter.tags ? Object.entries(meter.tags).filter(([k]) => k !== ZONE_TAG_KEY && !EXCLUDED_TAG_KEYS.has(k)) : []

/**
 * Identity of a meter, made of its name and all its tags. The REST API returns one row per factory
 * and per publication, hence several rows sharing the very same identity.
 */
const meterKey = (meter: TimeSeriesMeter, ignoredTagKey?: string): string => {
  const tags = Object.entries(meter.tags ?? {})
      .filter(([key]) => key !== ignoredTagKey)
      .sort(([left], [right]) => left.localeCompare(right))
      .map(([key, value]) => `${key}=${value}`)
      .join(',')

  return `${meter.name}|${tags}`
}

const _timestampOf = (meter: TimeSeriesMeter): number => Date.parse(meter.timestamp) || 0

/**
 * Only the latest snapshot of each distinct meter identity, in order of first appearance.
 */
const displayedMeters = computed(() => {
  const latestByIdentity = new Map<string, TimeSeriesMeter>()
  props.meters.forEach((meter) => {
    const key = meterKey(meter)
    const alreadyKept = latestByIdentity.get(key)
    if (!alreadyKept || _timestampOf(meter) >= _timestampOf(alreadyKept)) {
      latestByIdentity.set(key, meter)
    }
  })

  return [...latestByIdentity.values()]
})

/**
 * Orders the meters without zone first, then by zone in alphabetical order.
 */
const _compareZones = (left: TimeSeriesMeter, right: TimeSeriesMeter): number => {
  const leftZone = zoneOf(left)
  const rightZone = zoneOf(right)
  if (leftZone === rightZone) return 0
  if (leftZone === undefined) return -1
  if (rightZone === undefined) return 1
  return leftZone.localeCompare(rightZone)
}

/**
 * Identity of a meter as displayed: its name and its displayed tags, the zone excepted.
 */
const _displayedKey = (meter: TimeSeriesMeter): string =>
    `${meter.name}|${filteredTags(meter).sort(([left], [right]) => left.localeCompare(right)).map(([k, v]) => `${k}=${v}`).join(',')}`

/**
 * Meters of the same identity, the zone excepted. The meter without zone sums up the meters of all the zones: when
 * there is only one zone, it repeats the meter of that zone and is not kept.
 */
const _withoutSingleZoneTotal = (meters: TimeSeriesMeter[]): TimeSeriesMeter[] => {
  const zonedMeters = meters.filter((meter) => zoneOf(meter) !== undefined)
  return zonedMeters.length === 1 ? zonedMeters : meters
}

/**
 * Displayed meters grouped by name and displayed tags other than the zone, the meters of a group being ordered by
 * zone. The tags that are not displayed are ignored to group the meters, so that the rows of a group are not split
 * into groups looking the same.
 * The groups of a same name follow each other, in order of first appearance, and only the first one displays the name.
 */
const meterGroups = computed(() => {
  const metersByIdentity = new Map<string, TimeSeriesMeter[]>()
  displayedMeters.value.forEach((meter) => {
    const key = meterKey(meter, ZONE_TAG_KEY)
    metersByIdentity.set(key, [...(metersByIdentity.get(key) ?? []), meter])
  })

  const metersByDisplayedKey = new Map<string, TimeSeriesMeter[]>()
  ;[...metersByIdentity.values()].flatMap(_withoutSingleZoneTotal).forEach((meter) => {
    const key = _displayedKey(meter)
    metersByDisplayedKey.set(key, [...(metersByDisplayedKey.get(key) ?? []), meter])
  })

  const nameOrder = [...new Set(displayedMeters.value.map((meter) => meter.name))]

  return [...metersByDisplayedKey]
      .map(([key, meters]) => ({key, name: meters[0]!.name, meters: meters.sort(_compareZones)}))
      .sort((left, right) => nameOrder.indexOf(left.name) - nameOrder.indexOf(right.name))
      .map((group, index, groups) => ({...group, showName: index === 0 || groups[index - 1]!.name !== group.name}))
})

/**
 * Separates the meters of different names with a line, and the tag groups of the same name with a dashed line.
 */
const groupBorderCls = (showName: boolean, indexInGroup: number): string => {
  if (indexInGroup > 0) return ''
  return showName
      ? 'border-t border-gray-100 dark:border-gray-700'
      : 'border-t border-dashed border-gray-100 dark:border-gray-700'
}

const headRowCls = computed(() =>
    props.variant === 'nested'
        ? 'bg-white dark:bg-primary-900'
        : 'bg-gray-50 dark:bg-primary-800',
)

/**
 * Format an ISO-8601 duration as a human-readable millisecond value.
 */
const _formatDuration = (d: string): string => DurationFormatHelper.formatIso(d)

const meterValueOrMean = (meter: TimeSeriesMeter): string => {
  if (meter.mean != null) return String(meter.mean)
  if (meter.meanDuration != null) return _formatDuration(meter.meanDuration)
  if (meter.value != null) return String(meter.value)
  return '—'
}

const meterMax = (meter: TimeSeriesMeter): string => {
  if (meter.max != null) return String(meter.max)
  if (meter.maxDuration != null) return _formatDuration(meter.maxDuration)
  return '—'
}

/**
 * Prefix of the percentile keys in the additional values of the meters.
 */
const PERCENTILE_PREFIX = 'percentile_'

/**
 * Returns the percentiles of the meter as label and formatted value: durations for the timers,
 * plain values for the other meters.
 */
const filteredPercentiles = (meter: TimeSeriesMeter): [string, string][] => {
  if (meter.percentileDurations) {
    return Object.entries(meter.percentileDurations)
        .map(([percentage, duration]): [string, string] => [formatPctLabel(percentage), _formatDuration(duration)])
  }

  return Object.entries(meter.other ?? {})
      .filter(([key]) => key.startsWith(PERCENTILE_PREFIX))
      .map(([key, value]): [string, string] => [formatPctLabel(key.replace(PERCENTILE_PREFIX, '')), String(value)])
}

/**
 * Format the label of the percentile based on the percentage.
 * For example, 99.9 is returned as p99.9 and 50.0 as p50.
 */
const formatPctLabel = (percentage: string): string => 'p' + percentage.replace(/\.0$/, '')
</script>
