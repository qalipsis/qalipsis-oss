// Formats accepted by the head for the values of the parameters, by type.
const INTEGER_PATTERN = /^[+-]?\d+$/
const DECIMAL_PATTERN = /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/
const BOOLEAN_PATTERN = /^(true|false)$/i
// A number of milliseconds, a number with a unit such as `1.5s`, or an ISO-8601 duration such as `PT1M30S`.
const SIMPLE_DURATION_PATTERN = /^-?\d+(\.\d+)?\s*(ms|s|m|h|d)?$/
const ISO_DURATION_PATTERN = /^[+-]?P(?=\d|T\d)(\d+D)?(T(?=\d)(\d+H)?(\d+M)?(\d+([.,]\d+)?S)?)?$/i

const FORMAT_ERRORS: { [key in ScenarioParameterType]: string | undefined } = {
  string: undefined,
  integer: 'should be an integer',
  decimal: 'should be a decimal number',
  boolean: 'should be true or false',
  duration: 'should be a duration, such as 1500ms, 30s, 5m or PT1M30S',
}

export const ScenarioParameterHelper = {
  /**
   * Verifies a value against the type of the parameter.
   *
   * @returns the reason why the value is not valid, undefined when it is valid or empty.
   */
  formatError(type: ScenarioParameterType, value: string): string | undefined {
    const text = value.trim()
    if (!text) return undefined

    const isValid = {
      string: true,
      integer: INTEGER_PATTERN.test(text),
      decimal: DECIMAL_PATTERN.test(text),
      boolean: BOOLEAN_PATTERN.test(text),
      duration: SIMPLE_DURATION_PATTERN.test(text) || ISO_DURATION_PATTERN.test(text),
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
   * Builds the values of the form for the settable parameters of the scenario, from the values already set.
   */
  toConfigurationForm(
    scenario: ScenarioSummary,
    configuration: ConfigurationValueForm[] = [],
  ): ConfigurationValueForm[] {
    const values = new Map(configuration.map(({ key, value }) => [key, value]))

    return this.settableParameters(scenario).map(({ key }) => ({ key, value: values.get(key) ?? '' }))
  },

  /**
   * Required parameters of the scenario, except the secrets, that have no value in the form.
   */
  missingRequiredParameters(
    scenario: ScenarioSummary,
    configuration: ConfigurationValueForm[] = [],
  ): ScenarioParameterSummary[] {
    const keysWithValue = new Set(configuration.filter(({ value }) => value.trim()).map(({ key }) => key))

    return this.settableParameters(scenario).filter(({ key, required }) => required && !keysWithValue.has(key))
  },

  /**
   * Converts the values of the form into the configuration of the scenario request, ignoring the empty ones,
   * which keep the defaults of the scenario.
   *
   * @returns the configuration, undefined when no value is set.
   */
  toConfiguration(configuration: ConfigurationValueForm[] = []): { [key: string]: string } | undefined {
    const entries = configuration
      .map(({ key, value }) => [key, value.trim()] as const)
      .filter(([, value]) => value)

    return entries.length ? Object.fromEntries(entries) : undefined
  },

  /**
   * Converts the configuration of a scenario request into the values of the form.
   */
  fromConfiguration(configuration?: { [key: string]: string }): ConfigurationValueForm[] {
    return Object.entries(configuration ?? {}).map(([key, value]) => ({ key, value }))
  },
}
