package com.example.hermes.features.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.hermes.core.model.ClarifyPayload
import com.example.hermes.features.chat.clarifyFreeTextAnswer
import com.example.hermes.theme.*
import androidx.compose.ui.res.stringResource
import com.example.hermes.R

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClarifyCard(
    clarify: ClarifyPayload,
    onSelectOption: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = OnyxDarkSurfaceVariant),
        border = CardDefaults.outlinedCardBorder().copy(
            brush = androidx.compose.ui.graphics.SolidColor(HermesPrimary.copy(alpha = 0.6f))
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(HermesPrimaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.HelpOutline,
                        contentDescription = null,
                        tint = HermesPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Text(
                    text = stringResource(R.string.chat_clarification_needed),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = HermesPrimary
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = clarify.question,
                style = MaterialTheme.typography.bodyMedium,
                color = HermesTextPrimary
            )

            if (clarify.options.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    clarify.options.forEach { option ->
                        AssistChip(
                            onClick = { onSelectOption(option) },
                            label = { Text(option) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = HermesToolBackground,
                                labelColor = HermesPrimary
                            ),
                            shape = RoundedCornerShape(8.dp)
                        )
                    }
                }
            }

            // Free-text reply: the only way to answer an open question, and "other" when options exist.
            var typed by rememberSaveable(clarify.question) { mutableStateOf("") }
            val answer = clarifyFreeTextAnswer(typed)
            Spacer(modifier = Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    placeholder = {
                        Text(
                            text = stringResource(
                                if (clarify.options.isEmpty()) R.string.chat_clarify_answer_hint
                                else R.string.chat_clarify_other_hint
                            ),
                            color = HermesTextMuted
                        )
                    },
                    shape = RoundedCornerShape(12.dp),
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = OnyxDarkBackground,
                        unfocusedContainerColor = OnyxDarkBackground,
                        focusedBorderColor = HermesPrimary,
                        unfocusedBorderColor = OnyxBorder
                    ),
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                IconButton(
                    onClick = { answer?.let(onSelectOption) },
                    enabled = answer != null,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(if (answer != null) HermesPrimary else OnyxDarkBackground)
                ) {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = stringResource(R.string.chat_clarify_send),
                        tint = if (answer != null) androidx.compose.ui.graphics.Color.Black else HermesTextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
