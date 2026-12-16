package com.example.hermes.tdah.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.example.hermes.tdah.agent.InlineMarkdown

/** [InlineMarkdown] spans as styled text: bold, monospace code, the rest as written. */
fun inlineText(spans: List<InlineMarkdown.Span>): AnnotatedString = buildAnnotatedString {
    spans.forEach { span ->
        when (span.style) {
            InlineMarkdown.Style.Plain -> append(span.text)
            InlineMarkdown.Style.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(span.text) }
            InlineMarkdown.Style.Code -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(span.text) }
        }
    }
}
