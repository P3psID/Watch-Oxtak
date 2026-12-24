package com.oxtak.keyboard

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** Browser input hints derived from Android's focused editor. */
internal enum class RemoteField(val preview: String) {
    TEXT("Oxtak demo"),
    MULTILINE("Oxtak demo"),
    EMAIL("oxtak-test@example.com"),
    WEB_ADDRESS("https://example.com"),
    PHONE("+15550100100"),
    NUMBER("12345"),
    DECIMAL("12.34"),
    DATE_TIME("01/02/2030"),
    PASSWORD("Oxtak-Demo!"),
    PIN("123456");

    val isPassword: Boolean get() = this == PASSWORD || this == PIN

    companion object {
        fun forEditor(editor: EditorInfo?): RemoteField? {
            val inputType = editor?.inputType ?: return null
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            val privateEditor = editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0
            return when (inputType and InputType.TYPE_MASK_CLASS) {
                InputType.TYPE_CLASS_TEXT -> when {
                    variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                        variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                        variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> PASSWORD
                    variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                        variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> EMAIL
                    variation == InputType.TYPE_TEXT_VARIATION_URI -> WEB_ADDRESS
                    privateEditor -> null
                    inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 -> MULTILINE
                    else -> TEXT
                }
                InputType.TYPE_CLASS_NUMBER -> when {
                    variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD -> PIN
                    privateEditor -> null
                    inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0 -> DECIMAL
                    else -> NUMBER
                }
                InputType.TYPE_CLASS_PHONE -> PHONE
                InputType.TYPE_CLASS_DATETIME -> DATE_TIME
                else -> null
            }
        }
    }
}
