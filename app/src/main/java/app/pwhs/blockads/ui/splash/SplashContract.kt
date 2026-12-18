package app.pwhs.blockads.ui.splash

data object SplashUiState

sealed interface SplashUiIntent {
    data object Start : SplashUiIntent
}

typealias SplashUiEffect = SplashEvent
