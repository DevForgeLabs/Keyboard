package com.devforgelabs.ghosttype.ime

import android.text.InputType
import android.view.inputmethod.EditorInfo

data class EditorSecurityProfile(
    val isSensitiveField: Boolean,
    val isCodeOrUrlOrEmail: Boolean,
    val isNoSuggestionsRequested: Boolean
)

object EditorContextAnalyzer {
    fun analyze(info: EditorInfo?): EditorSecurityProfile {
        if (info == null) {
            return EditorSecurityProfile(
                isSensitiveField = false,
                isCodeOrUrlOrEmail = false,
                isNoSuggestionsRequested = false
            )
        }
        val inputType = info.inputType
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val flags = inputType and InputType.TYPE_MASK_FLAGS
        val imeOptions = info.imeOptions

        val isPassword = (klass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        )) || (klass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)

        val noPersonalizedLearning = (imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
        val noSuggestions = (flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0

        val isCodeOrAddress = klass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_URI ||
            variation == InputType.TYPE_TEXT_VARIATION_FILTER
        )

        return EditorSecurityProfile(
            isSensitiveField = isPassword || noPersonalizedLearning,
            isCodeOrUrlOrEmail = isCodeOrAddress,
            isNoSuggestionsRequested = noSuggestions
        )
    }
}
