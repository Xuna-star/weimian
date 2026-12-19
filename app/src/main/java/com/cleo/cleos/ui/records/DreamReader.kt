package com.cleo.cleos.ui.records

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.SereinPanel

private val DreamInk = Color(0xFF33231F)
private val DreamDate = Color(0xFF5E463E)
private val DreamSeal = Color(0xFF4A3024)

/**
 * Native text layer over the opened 3D parchment. The scroll model stays in the WebView, but the
 * record itself is laid out here: older WebViews collapsed the HTML reader box to zero width on
 * `min(76vw, 50vh)` and clipped the title/body, leaving only the close label.
 */
@Composable
internal fun DreamReader(
    entry: SereinPanel.Entry,
    width: Dp,
    height: Dp,
    onFold: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(entry.id, entry.body) { scroll.scrollTo(0) }
    Column(modifier.width(width).height(height).padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(1.dp))
            Text(
                entry.title.ifBlank { "梦" }, color = DreamInk, fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold, fontSize = 10.5.sp, lineHeight = 15.sp,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
            )
            if (entry.date.isNotBlank()) Text(
                entry.date, color = DreamDate, fontFamily = FontFamily.Serif,
                fontSize = 6.5.sp, lineHeight = 10.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
            )
            Text(
                entry.body, color = DreamInk, fontFamily = FontFamily.Serif,
                fontSize = 8.5.sp, lineHeight = 16.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
        }
        Box(
            Modifier.fillMaxWidth().height(36.dp).clickable(role = Role.Button, onClick = onFold),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "收起长卷", color = DreamSeal, fontFamily = FontFamily.Serif,
                fontSize = 8.sp, lineHeight = 12.sp, textAlign = TextAlign.Center,
            )
        }
    }
}
