import { DateTime, Duration } from 'luxon'
import type { TimeSeriesAggregationResult, TimeSeriesValues } from '@webapp-types/time-series'

const hashString = (s: string): number => {
  let h = 2166136261
  for (let i = 0; i < s.length; i++) {
    h ^= s.charCodeAt(i)
    h = Math.imul(h, 16777619)
  }

  return h >>> 0
}

const seriesParams = (seriesRef: string) => {
  const h = hashString(seriesRef)
  const base = 100 + (h % 400)
  const amplitude = 50 + ((h >>> 8) % 300)
  const periodMs = (60 + ((h >>> 16) % 240)) * 1000
  const jitterScale = 10 + ((h >>> 24) % 40)

  return { base, amplitude, periodMs, jitterScale }
}

export interface AggregationArgs {
  series: string[]
  campaigns: string[]
  from?: string
  until?: string
  timeframe?: string
}

/**
 * Window and size of the time-buckets actually applied to an aggregation, as reported by the Head in the headers
 * X-Applied-From, X-Applied-Until and X-Applied-Timeframe.
 */
export interface AppliedTimeWindow {
  from: DateTime
  until: DateTime
  timeframe: Duration
}

/**
 * Resolves the window and timeframe of an aggregation from the request, or returns undefined when they are invalid.
 */
export const resolveAppliedWindow = (args: AggregationArgs): AppliedTimeWindow | undefined => {
  const until = args.until ? DateTime.fromISO(args.until) : DateTime.utc()
  const from = args.from ? DateTime.fromISO(args.from) : until.minus({ hours: 1 })
  const timeframe = args.timeframe ? Duration.fromISO(args.timeframe) : Duration.fromObject({ seconds: 30 })

  return timeframe.as('milliseconds') > 0 && from.isValid && until.isValid && until > from
    ? { from, until, timeframe }
    : undefined
}

export const generateAggregation = (
  args: AggregationArgs,
  window: AppliedTimeWindow | undefined = resolveAppliedWindow(args),
): Record<string, TimeSeriesValues> => {
  if (!window) {
    return Object.fromEntries(args.series.map((s) => [s, { values: [] }]))
  }
  const { from, until } = window
  const bucketMs = window.timeframe.as('milliseconds')

  const result: Record<string, TimeSeriesValues> = {}

  for (const seriesRef of args.series) {
    const { base, amplitude, periodMs, jitterScale } = seriesParams(seriesRef)
    const points: TimeSeriesAggregationResult[] = []
    const seed = hashString(seriesRef)

    for (const campaignKey of args.campaigns) {
      const campaignOffset = hashString(campaignKey) % periodMs
      let t = from.toMillis()
      let i = 0
      while (t < until.toMillis()) {
        const bucketStart = DateTime.fromMillis(t)
        const phase = (t + campaignOffset) / periodMs
        const jitter = (((seed + i * 2654435761) >>> 0) % 1000) / 1000 - 0.5
        const value = Math.max(0, base + amplitude * Math.sin(phase * 2 * Math.PI) + jitter * jitterScale)
        points.push({
          start: bucketStart.toISO()!,
          elapsed: Duration.fromMillis(t - from.toMillis()).toISO() ?? 'PT0S',
          campaign: campaignKey,
          value: Math.round(value * 100) / 100,
        })
        t += bucketMs
        i++
      }
    }
    result[seriesRef] = { values: points }
  }

  return result
}
