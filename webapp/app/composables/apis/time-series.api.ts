export const useTimeSeriesApi = () => {
  const { apiRaw$, get$ } = baseApi()

  /**
   * Fetches aggregated time series data for the given query parameters.
   *
   * @param queryParam The aggregation query parameters including series references, campaigns, time range, and timeframe.
   * @returns The aggregated results by series reference, and the window and timeframe actually applied by the Head.
   */
  const fetchTimeSeriesAggregation = async (
    queryParam: TimeSeriesAggregationQueryParam,
  ): Promise<TimeSeriesAggregation> => {
    const response = await apiRaw$<{ [key: string]: TimeSeriesValues }>('/time-series/aggregate', {
      method: 'GET',
      query: { ...queryParam },
    })

    return {
      values: response._data ?? {},
      appliedWindow: TimeSeriesHelper.toAppliedTimeWindow(response.headers),
    }
  }

  /**
   * Fetches campaign status summary statistics for the given time range.
   *
   * @param queryParam The query parameters including time range and optional timeframe offset.
   * @returns The list of campaign summary results.
   */
  const fetchCampaignSummary = (queryParam: CampaignSummaryResultQueryParams): Promise<CampaignSummaryResult[]> => {
    return get$<CampaignSummaryResult[], CampaignSummaryResultQueryParams>(
      '/time-series/summary/campaign-status',
      queryParam,
    )
  }

  return {
    fetchTimeSeriesAggregation,
    fetchCampaignSummary,
  }
}
