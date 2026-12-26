<template>
  <BaseModal
      :open="open"
      :title="'Delete series'"
      confirmBtnText="Delete"
      @close="emits('update:open', false)"
      @confirmBtnClick="handleConfirmButtonClick"
  >
    <section>
      <div>Do you want to delete the following data series:</div>
      <span class="text-bold">{{ modalContent }}</span>
    </section>
  </BaseModal>
</template>

<script setup lang="ts">
const props = defineProps<{
  open: boolean;
  modalContent: string;
  dataSeriesReferences: string[];
}>()
const emits = defineEmits<{
  (e: 'update:open', v: boolean): void
}>()
const seriesTableStore = useSeriesTableStore();
const toastStore = useToastStore();

const handleConfirmButtonClick = async () => {
  try {
    const {deleteDataSeries} = useDataSeriesApi();
    await deleteDataSeries(props.dataSeriesReferences);
    emits('update:open', false)
    toastStore.success({text: `Successfully delete ${props.modalContent}`});
  } catch (error) {
    toastStore.error({text: ErrorHelper.getErrorMessage(error)});
  }

  // When all the rows of the current page were deleted, the previous page is displayed.
  const displayedRows = seriesTableStore.dataSource ?? [];
  let pageIndex = seriesTableStore.currentPageIndex;
  if (displayedRows.length > 0 && displayedRows.every(row => props.dataSeriesReferences.includes(row.reference))) {
    // Sets the current page index to the previous one.
    pageIndex = seriesTableStore.currentPageIndex - 1 >= 0 ? seriesTableStore.currentPageIndex - 1 : 0;
  }

  seriesTableStore.$patch({
    currentPageIndex: pageIndex,
    selectedRows: [],
    selectedRowKeys: []
  })

  await seriesTableStore.fetchDataSeriesTableDataSource();
}

</script>
