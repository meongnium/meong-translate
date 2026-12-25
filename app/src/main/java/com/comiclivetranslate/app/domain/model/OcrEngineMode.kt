package com.comiclivetranslate.app.domain.model

enum class OcrEngineMode(val key: String) {
    FAST_MLKIT("fast_mlkit"),
    SHARP_ONNX("sharp_onnx");

    companion object {
        fun fromKey(key: String?): OcrEngineMode =
            entries.firstOrNull { it.key == key } ?: FAST_MLKIT
    }
}
