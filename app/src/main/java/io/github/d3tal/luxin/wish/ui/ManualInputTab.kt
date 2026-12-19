package io.github.d3tal.luxin.wish.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import io.github.d3tal.luxin.wish.parser.WishUrlParseResult
import io.github.d3tal.luxin.wish.parser.WishUrlParser
import io.github.d3tal.luxin.wish.ui.theme.Spacing

@Composable
fun ManualInputTab(
    isModuleMode: Boolean,
    onReadClipboard: () -> String?,
    onDeliverUrl: (ParsedWishUrl) -> Unit,
    onCopyUrl: (ParsedWishUrl) -> Unit,
    modifier: Modifier = Modifier
) {
    var rawText by rememberSaveable { mutableStateOf("") }
    val parseResult = remember(rawText) {
        if (rawText.isBlank()) null else WishUrlParser.parseUserInput(rawText)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.m)
    ) {
        LuxinCard {
            Text(
                text = "Ручной ввод ссылки",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Подходит, если Отладка по Wi-Fi недоступна на устройстве или ссылка уже скопирована с ПК / другого инструмента. Можно вставить как чистый URL, так и фрагмент logcat — модуль сам выделит ссылку и проверит параметры.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = rawText,
                onValueChange = { rawText = it },
                label = { Text("Wish History URL или фрагмент лога") },
                placeholder = { Text("https://gs.hoyoverse.com/...&authkey=...") },
                minLines = 4,
                maxLines = 8,
                isError = parseResult is WishUrlParseResult.Error,
                supportingText = if (parseResult is WishUrlParseResult.Error) {
                    { Text(parseResult.message) }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s)
            ) {
                OutlinedButton(
                    onClick = {
                        val clip = onReadClipboard()
                        if (!clip.isNullOrBlank()) {
                            rawText = clip
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.s))
                    Text("Из буфера")
                }
                OutlinedButton(
                    onClick = { rawText = "" },
                    enabled = rawText.isNotEmpty()
                ) {
                    Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Очистить")
                }
            }
        }

        if (parseResult is WishUrlParseResult.Success) {
            ParsedUrlResultCard(
                parsed = parseResult.parsed,
                sourceLabel = "Ручной ввод · структура ссылки подтверждена",
                isModuleMode = isModuleMode,
                onDeliverToLuxin = { onDeliverUrl(parseResult.parsed) },
                onCopyUrl = { onCopyUrl(parseResult.parsed) }
            )
        }
    }
}
