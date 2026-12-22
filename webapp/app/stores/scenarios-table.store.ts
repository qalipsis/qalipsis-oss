interface ScenarioTableState {
  pageSize: number
  dataSource: ScenarioSummary[]
  selectedRows: ScenarioSummary[]
  allScenarios: ScenarioSummary[]
  selectedRowKeys: string[]
  query: string
  rowSelectionEnabled: boolean
  scenarioConfig: { [key: string]: ScenarioConfigurationForm }
}

export const useScenarioTableStore = defineStore('ScenarioTable', {
  state: (): ScenarioTableState => {
    return {
      pageSize: TableHelper.defaultPageSize,
      dataSource: [],
      selectedRows: [],
      selectedRowKeys: [],
      scenarioConfig: {},
      allScenarios: [],
      query: '',
      rowSelectionEnabled: true,
    }
  },
  getters: {
    /**
     * Whether a selected scenario cannot be executed yet: it is not configured, or a value of a required parameter
     * is missing, for example when the scenario declared new parameters since the campaign was scheduled.
     */
    isIncomplete: (state) => (scenarioName: string): boolean => {
      const form = state.scenarioConfig[scenarioName]
      const scenario = state.allScenarios.find(({ name }) => name === scenarioName)
      return !form || (!!scenario && ScenarioParameterHelper.missingRequiredParameters(scenario, form.configuration).length > 0)
    },
  },
  actions: {
    async refreshScenarios(): Promise<void> {
      const { fetchScenarios } = useScenarioApi()
      const scenarios = await fetchScenarios()
      const query = this.query ? TableHelper.getSanitizedQuery(this.query) : ''
      const filteredScenarios = SearchHelper.performFuzzySearch(query, scenarios, ['name']) ?? []

      this.dataSource = filteredScenarios
    },
  },
})
