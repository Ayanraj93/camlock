package com.raj.camlock

import android.content.Context
import java.util.Locale

object Lang {
    const val EN = "en"
    const val HI = "hi"

    fun isHindi(c: Context): Boolean = Policy.lang(c) == HI

    fun t(c: Context, en: String, hi: String): String = if (isHindi(c)) hi else en

    fun formatDuration(c: Context, ms: Long): String {
        val totalSec = ((ms + 999L) / 1000L).coerceAtLeast(1L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (isHindi(c)) {
            when {
                hours > 0L -> String.format(Locale.US, "%d घंटा %02d मिनट %02d सेकंड", hours, mins, secs)
                mins > 0L -> String.format(Locale.US, "%d मिनट %02d सेकंड", mins, secs)
                else -> String.format(Locale.US, "%d सेकंड", secs)
            }
        } else {
            when {
                hours > 0L -> String.format(Locale.US, "%d hr %02d min %02d sec", hours, mins, secs)
                mins > 0L -> String.format(Locale.US, "%d min %02d sec", mins, secs)
                else -> String.format(Locale.US, "%d sec", secs)
            }
        }
    }

    fun fixedQuestions(c: Context): List<String> = if (isHindi(c)) {
        listOf(
            "आपके बचपन के सबसे अच्छे दोस्त का नाम क्या है?",
            "आपके पहले स्कूल का नाम क्या है?",
            "आपका पहला फोन कौन-सा था?",
            "आप किस शहर या गांव में पैदा हुए थे?",
            "आपके पहले पालतू जानवर का नाम क्या है?",
            "आपका सबसे पसंदीदा खाना कौन-सा है?",
            "आपकी सबसे पसंदीदा फिल्म या शो कौन-सा है?"
        )
    } else {
        listOf(
            "What is the name of your best childhood friend?",
            "What is the name of your first school?",
            "What was your first phone?",
            "Which city or village were you born in?",
            "What was the name of your first pet?",
            "What is your favourite food?",
            "What is your favourite movie or show?"
        )
    }
}
