package com.comiclivetranslate.app

import android.app.Application
import android.content.Context
import com.comiclivetranslate.app.data.ocr.OnnxOcrModelManager
import com.comiclivetranslate.app.data.preferences.SettingsRepository
import com.comiclivetranslate.app.data.state.ServiceStateHolder
import com.comiclivetranslate.app.data.translation.MlKitModelManager
import com.comiclivetranslate.app.data.translation.MlKitTranslationEngine
import com.comiclivetranslate.app.data.update.UpdateChecker
import com.comiclivetranslate.app.domain.translation.TranslationEngine

class AppContainer(appContext: Context) {
    val settingsRepository = SettingsRepository(appContext)
    val modelManager = MlKitModelManager()
    val onnxModelManager = OnnxOcrModelManager(appContext)
    val serviceStateHolder = ServiceStateHolder()
    val updateChecker = UpdateChecker()

    fun createTranslationEngine(): TranslationEngine =
        MlKitTranslationEngine(onnxModelManager = onnxModelManager)
}

class ComicTranslateApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(applicationContext)
    }
}
