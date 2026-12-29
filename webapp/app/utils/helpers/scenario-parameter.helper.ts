import {Duration} from 'luxon'

// Formats accepted by the head for the values of the parameters, by type.
const INTEGER_PATTERN = /^[+-]?\d+$/
const DECIMAL_PATTERN = /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/
const BOOLEAN_PATTERN = /^(true|false)$/i
// A duration is set as a positive number of the unit chosen in the form.
const POSITIVE_DECIMAL_PATTERN = /^\+?(\d+\.?\d*|\.\d+)$/

// Unit proposed for a duration without value.
const DEFAULT_DURATION_UNIT: TimeframeUnit = 'SEC'

const FORMAT_ERRORS: { [key in ScenarioParameterType]: string | undefined } = {
  string: undefined,
  integer: 'should be an integer',
  decimal: 'should be a decimal number',
  boolean: 'should be true or false',
  duration: 'should be a positive number',
}

export const ScenarioParameterHelper = {
  /**
   * Verifies a value against the type of the parameter.
   *
   * @returns the reason why the value is not valid, undefined when it is valid or empty.
   */
  formatError(type: ScenarioParameterType, value: string): string | undefined {
    const text = (value ?? '').trim()
    if (!text) return undefined

    const isValid = {
      string: true,
      integer: INTEGER_PATTERN.test(text),
      decimal: DECIMAL_PATTERN.test(text),
      boolean: BOOLEAN_PATTERN.test(text),
      duration: POSITIVE_DECIMAL_PATTERN.test(text),
    }[type] ?? true

    return isValid ? undefined : FORMAT_ERRORS[type]
  },

  /**
   * Parameters whose value can be set in a campaign: the secrets are provided by the secrets of the tenant
   * and are never part of the configuration of a campaign.
   */
  settableParameters(scenario: ScenarioSummary): ScenarioParameterSummary[] {
    return (scenario.parameters ?? []).filter((parameter) => !parameter.secret)
  },

  /**
   * Builds the values of the form from the values already set: one per settable parameter of the scenario, in their
   * order, followed by the values of the parameters the scenario does not declare.
   */
  toConfigurationForm(
    scenario: ScenarioSummary,
    configuration: ConfigurationValueForm[] = [],
  ): ConfigurationValueForm[] {
    const values = new Map(configuration.map((entry) => [entry.key, entry]))
    const declaredKeys = new Set((scenario.parameters ?? []).map(({ key }) => key))
    const declaredValues = this.settableParameters(scenario).map(({ key, type }) => {
      const value = values.get(key)?.value ?? ''
      const unit = values.get(key)?.unit
      if (type !== ScenarioParameterTypeConstant.DURATION) return { key, value }
      // A duration already set in the form keeps its unit; an ISO-8601 one is converted.
      return unit ? { key, value, unit } : { key, ...this.toDurationForm(value) }
    })

    return [...declaredValues, ...configuration.filter(({ key }) => !declaredKeys.has(key))]
  },

  /**
   * Verifies the key of a parameter the scenario does not declare, against the keys of all the values of the form.
   *
   * @returns the reason why the key is not valid, undefined when it is valid.
   */
  additionalKeyError(scenario: ScenarioSummary, key: string, keys: string[]): string | undefined {
    const text = (key ?? '').trim()
    if (!text) return 'is required'
    if ((scenario.parameters ?? []).some((parameter) => parameter.key === text)) return 'is declared by the scenario'
    return keys.filter((other) => (other ?? '').trim() === text).length > 1 ? 'is already set' : undefined
  },

  /**
   * Required parameters of the scenario, except the secrets, that have no value in the form.
   */
  missingRequiredParameters(
    scenario: ScenarioSummary,
    configuration: ConfigurationValueForm[] = [],
  ): ScenarioParameterSummary[] {
    const keysWithValue = new Set(configuration.filter(({ value }) => (value ?? '').trim()).map(({ key }) => key))

    return this.settableParameters(scenario).filter(({ key, required }) => required && !keysWithValue.has(key))
  },

  /**
   * Converts the values of the form into the configuration of the scenario request, ignoring the empty ones,
   * which keep the defaults of the scenario. The values of the parameters the scenario does not declare are sent as
   * strings, like the others.
   *
   * @returns the configuration, undefined when no value is set.
   */
  toConfiguration(configuration: ConfigurationValueForm[] = []): { [key: string]: string } | undefined {
    const entries = configuration
      .map(({ key, value, unit }) => [key.trim(), this.toConfigurationValue(`${value ?? ''}`.trim(), unit)] as const)
      .filter(([key, value]) => key && value)

    return entries.length ? Object.fromEntries(entries) : undefined
  },

  /**
   * Converts a value of the form into the one of the configuration: a duration as ISO-8601, such as `PT1.5S`.
   */
  toConfigurationValue(value: string, unit?: TimeframeUnit): string {
    return value && unit ? TimeframeHelper.toIsoStringDuration(+value, unit) : value
  },

  /**
   * Converts the ISO-8601 value of a duration parameter into a number of the largest unit expressing it as a whole
   * number. A value that is not an ISO-8601 duration is kept as is, to be fixed by the user.
   */
  toDurationForm(value: string): { value: string; unit: TimeframeUnit } {
    const ms = value ? Duration.fromISO(value).as('milliseconds') : Number.NaN
    if (Number.isNaN(ms)) return { value, unit: DEFAULT_DURATION_UNIT }

    const unit = TimeframeHelper.largestWholeUnit(ms)
    return { value: `${TimeframeHelper.fromMs(ms, unit)}`, unit }
  },

  /**
   * Converts the configuration of a scenario request into the values of the form.
   */
  fromConfiguration(configuration?: { [key: string]: string }): ConfigurationValueForm[] {
    return Object.entries(configuration ?? {}).map(([key, value]) => ({ key, value }))
  },
}
