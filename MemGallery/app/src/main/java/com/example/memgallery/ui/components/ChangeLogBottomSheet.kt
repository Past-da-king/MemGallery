package com.example.memgallery.ui.components

import com.example.memgallery.ui.design.MemSheet
import android.widget.TextView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.memgallery.R
import io.noties.markwon.Markwon

/** Markdown colours for the changelog body, following the active light or dark scheme. */
internal fun applyChangeLogThemeColors(textView: TextView, colorScheme: ColorScheme) {
    textView.setTextColor(colorScheme.onSurface.toArgb())
    textView.setLinkTextColor(colorScheme.primary.toArgb())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeLogBottomSheet(
    versionName: String,
    changeLog: String,
    onDismiss: () -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    MemSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = stringResource(R.string.changelog_title, versionName),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Black,
                color = MaterialTheme.colorScheme.primary
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            AndroidView(
                factory = { context ->
                    TextView(context).apply {
                        textSize = 16f
                        applyChangeLogThemeColors(this, colorScheme)
                    }
                },
                update = { textView ->
                    applyChangeLogThemeColors(textView, colorScheme)
                    Markwon.create(textView.context).setMarkdown(textView, changeLog)
                },
                modifier = Modifier.fillMaxWidth()
            )
            
            Spacer(modifier = Modifier.height(24.dp))
            
            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp)
            ) {
                Text(stringResource(R.string.changelog_button))
            }
        }
    }
}
