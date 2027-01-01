package com.aitranscriber.app.engine

/** The languages on offer, in the order they are shown. [code] is the model's own name for it; Hindi and Marathi share one model file. */
enum class Language(val code: String, val label: String, val englishName: String, val modelFile: String) {
    MARATHI("mr", "मराठी", "Marathi", "hi-mr-ur.tzf"),
    GUJARATI("gu", "ગુજરાતી", "Gujarati", "gu-bn-pa-si-or-as.tzf"),
    HINDI("hi", "हिन्दी", "Hindi", "hi-mr-ur.tzf"),
    ENGLISH("en", "English", "English", "en-ru-uk.tzf");

    companion object {
        fun of(code: String?): Language = entries.firstOrNull { it.code == code } ?: ENGLISH
    }
}
