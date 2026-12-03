package dev.aigw.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import dev.aigw.core.provider.CredentialBatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun CredentialBatchCard(providerId: String, busy: Boolean, onImport: (String, Boolean) -> Unit) {
    var expanded by remember(providerId) { mutableStateOf(false) }
    var raw by remember(providerId) { mutableStateOf("") }
    var error by remember(providerId) { mutableStateOf("") }
    var pickingTxt by androidx.compose.runtime.saveable.rememberSaveable(providerId) { mutableStateOf(false) }
    var onePerLine by remember(providerId) { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val txt = pickingTxt
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                        val out = StringBuilder()
                        val buffer = CharArray(4096)
                        while (true) {
                            val count = reader.read(buffer)
                            if (count < 0) break
                            require(out.length + count <= CredentialBatch.MAX_CHARS)
                            out.append(buffer, 0, count)
                        }
                        out.toString()
                    }
                }.getOrNull()
            }
            if (text == null) error = "无法读取文件，或文件超过大小限制" else { raw = text; onePerLine = txt; error = "" }
        }
    }
    SectionCard {
        OutlineActionButton(if (expanded) "收起批量导入" else "批量导入凭证") {
            expanded = !expanded
            if (!expanded) { raw = ""; error = ""; onePerLine = false }
        }
        if (expanded) {
            Text(if (providerId == "raccoon") "支持 CSV 的 Access Token 列，也可以每行粘贴一个回调链接或 Token。" else "使用与单条导入相同的凭证格式。每行一条，或粘贴 JSON 数组。")
            if (!busy) {
                OutlineActionButton("选择 TXT 文件（每行一条）") {
                    pickingTxt = true
                    picker.launch(arrayOf("*/*"))
                }
                OutlineActionButton("选择本地文件（自动识别格式）") {
                    pickingTxt = false
                    picker.launch(arrayOf("*/*"))
                }
            }
            if (onePerLine) Text("TXT 模式：每个非空行作为一条凭证")
            OutlinedTextField(
                value = raw, onValueChange = { if (it.length <= CredentialBatch.MAX_CHARS) raw = it },
                modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                label = { Text("凭证内容（隐藏）") }, visualTransformation = PasswordVisualTransformation(),
            )
            if (error.isNotEmpty()) Text(error)
            if (raw.isNotBlank() && !busy) OutlineActionButton("导入到当前供应商（最多 100 条）") {
                onImport(raw, onePerLine)
                raw = ""
                onePerLine = false
            }
        }
    }
}
