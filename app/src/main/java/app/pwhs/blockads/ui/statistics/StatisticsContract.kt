package app.pwhs.blockads.ui.statistics

sealed interface StatisticsUiIntent {
    data class SetDestinationTimeRange(val range: DestinationTimeRange) : StatisticsUiIntent
    data class SelectCountry(val iso: String?) : StatisticsUiIntent
    data class SetBlockReasonTimeRange(val range: DestinationTimeRange) : StatisticsUiIntent
}

sealed interface StatisticsUiEffect
