<template>
  <section
    class="group mb-4"
    data-testid="report-table"
  >
    <div class="flex items-center justify-between mb-2">
      <TimeSeriesBucketSize :applied-window="appliedWindow" />
      <div class="ml-auto opacity-0 transition-all ease-in-out duration-300 group-hover:opacity-100 group-focus-within:opacity-100">
        <BaseButton
          icon="qls-icon-delete"
          text="Delete"
          btn-style="outlined"
          @click="handleDeleteBtnClick"
        />
      </div>
    </div>
    <div class="flex">
      <BaseTable
        :data-source="tableData"
        :total-elements="tableData.length"
        :table-column-configs="ReportDetailsConfig.TABLE_COLUMNS"
        :page-size="TableHelper.defaultPageSize"
        :current-page-index="currentPageIndex"
        :all-data-source-included="true"
        :refresh-hidden="true"
        @page-change="handlePaginationChange"
        row-key="id"
      ></BaseTable>
      <div class="shrink-0 w-72 py-2 h-full">
        <SeriesPanel
          :preselectedDataSeriesReferences="preselectedDataSeriesReferences"
          :maximum="8"
          @selectedDataSeriesChange="handleSelectedDataSeriesChange($event)"
        />
      </div>
    </div>
  </section>
</template>

<script setup lang="ts">
const props = defineProps<{
  componentIndex: number
  dataSeries: DataSeries[]
}>()

const reportDetailsStore = useReportDetailsStore()
const { fetchTimeSeriesAggregation } = useTimeSeriesApi()
const { withFieldUnits } = useDataSeriesApi()
const toastStore = useToastStore()

const tableData = ref<ReportDetailsTableData[]>([])
const preselectedDataSeriesReferences = ref<string[]>([])
const currentPageIndex = ref<number>(0)
const appliedWindow = ref<AppliedTimeWindow>()

let selectedDataSeriesOptions: DataSeriesOption[] = []

onMounted(() => {
  preselectedDataSeriesReferences.value = props.dataSeries.map((dataSeries) => dataSeries.reference)
  selectedDataSeriesOptions = SeriesHelper.toDataSeriesOptions(props.dataSeries, [])
  _updateTableData(selectedDataSeriesOptions)
})

watch(
  () => [reportDetailsStore.activeCampaignOptions, reportDetailsStore.selectedScenarioNames],
  () => {
    _updateTableData(selectedDataSeriesOptions)
  },
)

const handlePaginationChange = (pageIndex: number) => {
  currentPageIndex.value = pageIndex
}

const handleDeleteBtnClick = () => {
  reportDetailsStore.deleteDataComponent(props.componentIndex)
}

const handleSelectedDataSeriesChange = (dataSeriesOptions: DataSeriesOption[]) => {
  selectedDataSeriesOptions = dataSeriesOptions
  const dataComponents = [...reportDetailsStore.dataComponents]
  const component = dataComponents[props.componentIndex]
  if (component) {
    component.datas = dataSeriesOptions
  }
  reportDetailsStore.$patch({
    dataComponents: dataComponents,
  })
  _updateTableData(dataSeriesOptions)
}

const _updateTableData = async (dataSeriesOptions: DataSeriesOption[]) => {
  const queryParam: TimeSeriesAggregationQueryParam = AggregationDataHelper.getTimeSeriesAggregationQueryParam({
    series: dataSeriesOptions.map((dataSeriesOption) => dataSeriesOption.reference),
    campaigns: reportDetailsStore.activeCampaignOptions.map((campaignOption) => campaignOption.key),
    selectedScenarios: reportDetailsStore.selectedScenarioNames,
    availableScenarios: reportDetailsStore.scenarioNames,
  })

  try {
    const timeSeriesAggregation = await fetchTimeSeriesAggregation(queryParam)
    appliedWindow.value = timeSeriesAggregation.appliedWindow
    const dataSeriesWithUnits = await withFieldUnits(dataSeriesOptions)
    tableData.value = ReportHelper.toReportDetailsTableData(
      timeSeriesAggregation.values,
      dataSeriesWithUnits,
      reportDetailsStore.activeCampaignOptions,
    )
  } catch (error) {
    toastStore.error({ text: ErrorHelper.getErrorMessage(error) })
  }
}
</script>
