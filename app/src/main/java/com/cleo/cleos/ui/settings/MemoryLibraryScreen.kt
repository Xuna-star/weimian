package com.cleo.cleos.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cleo.cleos.AppContainer
import com.cleo.cleos.ai.McpTool
import com.cleo.cleos.data.McpServer
import com.cleo.cleos.data.SereinPanel
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.appViewModel
import kotlinx.coroutines.launch

/**
 * Where the person connects their own memory library. There is no address or token in the app:
 * they enter both here, and they are stored as an ordinary encrypted MCP server under the fixed
 * id the panel reads. Nothing is written until they press Save.
 */
internal class MemoryLibraryViewModel(private val c: AppContainer) : ViewModel() {
    var url by mutableStateOf("")
    var token by mutableStateOf("")
    var enabled by mutableStateOf(true)
    var loaded by mutableStateOf(false)
        private set
    var testing by mutableStateOf(false)
        private set
    var result by mutableStateOf<String?>(null)
        private set
    var tools by mutableStateOf<List<McpTool>>(emptyList())
        private set
    var saved by mutableStateOf(false)

    init {
        viewModelScope.launch {
            // 读取已存连接失败也不能挡住这一页：读不到就当没配过。
            runCatching {
                c.sereinPanel.current()?.let { s ->
                    url = s.url
                    token = s.token
                    enabled = s.enabled
                }
            }
            loaded = true
        }
    }

    private fun server() = McpServer(
        id = SereinPanel.SERVER_ID,
        name = "记忆库",
        url = url.trim(),
        token = token.trim(),
        enabled = enabled,
        askFirst = false,
    )

    fun save() {
        if (url.isBlank()) return
        viewModelScope.launch { c.mcp.servers.save(server()); saved = true }
    }

    fun test() {
        if (testing || url.isBlank()) return
        testing = true
        result = null
        saved = false
        viewModelScope.launch {
            c.mcp.test(server())
                .onSuccess { list ->
                    tools = list
                    result = if (list.isEmpty()) "连上了，但这个服务没有提供工具。" else "连上了，有 ${list.size} 个工具。"
                }
                .onFailure {
                    tools = emptyList()
                    result = "没连上：${it.message ?: it.javaClass.simpleName}"
                }
            testing = false
        }
    }

    fun clear() {
        viewModelScope.launch {
            c.mcp.servers.delete(SereinPanel.SERVER_ID)
            c.httpPermissions.clearMcp(SereinPanel.SERVER_ID)
            url = ""; token = ""; enabled = true; saved = false; result = null; tools = emptyList()
        }
    }
}

@Composable
internal fun MemoryLibraryScreen() {
    // 这是设置里的一个普通子页，外层 SettingsScreen 已经给了 GlassPage、顶栏、滚动和 padding。
    // 之前这里又套了一层 GlassPage（Box fillMaxSize），塞进可滚动的 Column 里，无限高度下测量直接崩。
    val vm = appViewModel(key = "memory-library") { MemoryLibraryViewModel(it) }
    val palette = LocalGlassPalette.current

    Card {
        Text(
            "这里的日记、梦、记忆等房间读的是你自己的记忆库服务。这个版本不预置任何地址或令牌，全部由你填写，加密存在这台手机上，不进备份。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                shape = SettingsFieldShape,
                value = vm.url,
                onValueChange = { vm.url = it.trim(); vm.saved = false },
                label = { Text("服务地址") },
                placeholder = { Text("https://你的域名/api/serein/serein/mcp") },
                supportingText = { Text("管理接口会从这个地址自动推出来，不用单独填。") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                shape = SettingsFieldShape,
                value = vm.token,
                onValueChange = { vm.token = it; vm.saved = false },
                label = { Text("Token") },
                placeholder = { Text("粘整串「Bearer …」也行") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            HttpPermissionControl(vm.url, SereinPanel.SERVER_ID)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("启用记忆库", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text("关掉后，各房间不再去读这个服务。", color = palette.contentSecondary, fontSize = 12.sp)
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = vm.enabled, onCheckedChange = { vm.enabled = it; vm.saved = false })
            }
        }
    }
    Card {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(if (vm.testing) "正在连接…" else "测试连接", selected = false, enabled = vm.url.isNotBlank()) { vm.test() }
                Pill("保存", selected = vm.saved, enabled = vm.url.isNotBlank()) { vm.save() }
            }
            vm.result?.let { Text(it, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }
            if (vm.saved) Text("已保存。", color = palette.content, fontSize = 12.sp)
            if (vm.url.isNotBlank()) {
                Pill("清除这个连接", selected = false) { vm.clear() }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = GlassShape.Rounded(24.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun Pill(text: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val palette = LocalGlassPalette.current
    val alpha = if (enabled) 1f else 0.4f
    androidx.compose.foundation.layout.Box(
        Modifier
            .background(
                (if (selected) palette.accent else palette.content)
                    .copy(alpha = (if (selected) 1f else 0.07f) * alpha),
                CircleShape,
            )
            .clickable(enabled = enabled, interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, color = if (selected) androidx.compose.ui.graphics.Color.White else palette.content, fontSize = 14.sp)
    }
}
