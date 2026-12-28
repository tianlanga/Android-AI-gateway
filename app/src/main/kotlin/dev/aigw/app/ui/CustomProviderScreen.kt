package dev.aigw.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.aigw.core.gateway.CustomProviderConfig
import dev.aigw.core.provider.custom.CustomPresets
import dev.aigw.core.provider.custom.CustomProvider


/**
 * 自定义供应商的新建/编辑。
 *
 * 一屏填完三件事：连得上（地址 + Key）、看得见模型（拉取或手填）、存得下（名称与短名）。
 * 老流程把 Key 与模型留到详情页才可填，用户保存完拿到的是一个 0 账号、用不了的供应商。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CustomProviderScreen(
    existing: CustomProviderConfig?,
    providers: List<CustomProviderConfig>,
    existingKeys: List<String>,
    onSave: (CustomProviderConfig) -> Unit,
    onDelete: ((String) -> Unit)?,
    onFetchModels: (baseUrl: String, apiKey: String, userAgent: String, originator: String, keepBasePath: Boolean, onResult: (dev.aigw.core.provider.custom.ModelFetchResult) -> Unit) -> Unit,
    onBack: () -> Unit,
) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    // 历史前缀只在名称未改动时保留，不能把预设或手填的前缀永久锁住。
    var prefixOverride by remember { mutableStateOf<String?>(null) }
    val derived = CustomProviderConfig.deriveKey(name)
    val key = prefixOverride ?: existing?.prefixForName(name) ?: derived
    val normalizedKey = CustomProviderConfig.normalizeKey(key)
    var baseUrl by remember { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var protocol by remember { mutableStateOf(existing?.protocol ?: CustomProviderConfig.PROTOCOL_OPENAI) }
    var extras by remember { mutableStateOf(existing?.catalogExtra.orEmpty()) }
    var extrasUrl by remember { mutableStateOf(existing?.baseUrl.orEmpty()) }
    var originator by remember { mutableStateOf(existing?.originator.orEmpty()) }
    var streamOnly by remember { mutableStateOf(existing?.streamOnly.orEmpty()) }
    var userAgent by remember { mutableStateOf(existing?.userAgent.orEmpty()) }
    var apiKeysText by remember { mutableStateOf(existingKeys.joinToString("\n")) }
    var modelsText by remember { mutableStateOf(existing?.models.orEmpty().joinToString("\n")) }
    var advanced by remember { mutableStateOf(existing != null) }
    var fetched by remember { mutableStateOf<List<String>?>(null) }
    var fetchError by remember { mutableStateOf("") }
    var fetching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    // 选中的预设：只用于展示说明，用户改动字段后仍保留（方便对照）
    var presetId by remember { mutableStateOf("") }

    val baseUrlValue = baseUrl.trim()
    var keepBasePath by remember { mutableStateOf(existing?.keepBasePath ?: false) }
    val normalizedBase = CustomProvider.normalizeBaseUrl(baseUrlValue, keepBasePath)
    val firstKey = apiKeysText.lines().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
    val parsedModels = modelsText.lines().map { it.trim() }.filter { it.isNotEmpty() }

    PageScaffold(
        title = if (existing == null) "新建供应商" else "编辑供应商",
        subtitle = "OpenAI 兼容接口",
        leading = {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.clickable(onClick = onBack).padding(6.dp),
            )
        },
    ) {
        // 新建时给一排预设：Key 型渠道填地址这一步最容易错（每家都差一个 /v1 或 /v4），
        // 点一下就能拿到正确的地址与模型前缀，剩下的只是粘 Key。
        if (existing == null) {
            SectionCard {
                SectionLabel("快速预设")
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CustomPresets.ALL.forEach { preset ->
                        ChoiceChip(
                            text = preset.name,
                            selected = presetId == preset.id,
                            onClick = {
                                presetId = preset.id
                                name = preset.name
                                prefixOverride = preset.id
                                baseUrl = preset.baseUrl
                                keepBasePath = false
                                if (preset.models.isNotEmpty()) modelsText = preset.models.joinToString("\n")
                                fetchError = ""
                            },
                        )
                    }
                }
                CustomPresets.byId(presetId)?.let { preset ->
                    Text(
                        text = preset.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        SectionCard {
            SectionLabel("连接")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(text = "Chat Completions", selected = protocol == CustomProviderConfig.PROTOCOL_OPENAI,
                    onClick = { protocol = CustomProviderConfig.PROTOCOL_OPENAI })
                ChoiceChip(text = "Responses", selected = protocol == "responses",
                    onClick = { protocol = "responses" })
            }
            if (protocol == "responses" && !CustomProviderConfig.isStreamOnly(streamOnly)) {
                Text("Responses 兼容模式：等待上游完成后返回；客户端流式请求会转换为 SSE，非实时逐字输出。")
            }
            OutlinedTextField(
                value = name,
                onValueChange = { value ->
                    name = value
                    prefixOverride = null
                },
                label = { Text("名称") },
                placeholder = { Text("给自己看的名字") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("接口地址") },
                placeholder = { Text("https://api.example.com") },
                singleLine = true,
                supportingText = {
                    Text(
                        text = if (normalizedBase.isEmpty()) {
                            "填写接口根地址，在下方选择是否自动补 /v1"
                        } else {
                            "实际请求 $normalizedBase/${if (protocol == "responses") "responses" else "chat/completions"}"
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(text = "自动补 /v1", selected = !keepBasePath, onClick = { keepBasePath = false })
                ChoiceChip(text = "保留原路径（Magpie）", selected = keepBasePath, onClick = { keepBasePath = true })
            }
            if (normalizedBase.isNotEmpty()) Text("模型列表：$normalizedBase/models")
            OutlinedTextField(
                value = userAgent,
                onValueChange = { userAgent = it.replace("\r", "").replace("\n", "") },
                label = { Text("User-Agent（可选）") },
                placeholder = { Text("填写供应商要求的 UA") },
                supportingText = { Text("用于获取模型、对话及语音转写；留空使用默认 UA") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = originator,
                onValueChange = { originator = it.filter { c -> c in ' '..'~' } },
                label = { Text("header.originator（可选）") },
                supportingText = { Text("填写值或 header.originator=值；留空不发送") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = streamOnly,
                onValueChange = { streamOnly = it },
                label = { Text("streamOnly（仅上游对话）") },
                placeholder = { Text("yes / no") },
                supportingText = {
                    Text(if (CustomProviderConfig.isStreamOnly(streamOnly)) {
                        "强制上游流式；非流式客户端仍收到完整回复"
                    } else {
                        "yes、true、1、on 开启；留空或其他值沿用协议默认行为"
                    })
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = apiKeysText,
                onValueChange = { apiKeysText = it },
                label = { Text("API Key") },
                placeholder = { Text("一行一个，多个 Key 轮流使用") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionLabel("模型")
                Spacer(Modifier.weight(1f))
                Row(
                    modifier = Modifier.clickable(enabled = !fetching) {
                        when {
                            baseUrlValue.isEmpty() -> fetchError = "先填写接口地址"
                            firstKey.isEmpty() -> fetchError = "先填写 API Key"
                            else -> {
                                fetchError = ""
                                fetching = true
                                onFetchModels(baseUrlValue, firstKey, userAgent.trim(), originator.trim(), keepBasePath) { result ->
                                    fetching = false
                                    if (result.error.isEmpty()) {
                                        extras = result.extras
                                        extrasUrl = baseUrlValue
                                        fetched = result.models
                                    } else fetchError = result.error
                                }
                            }
                        }
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        Icons.Filled.CloudDownload,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = when {
                            fetching -> "拉取中"
                            parsedModels.isEmpty() -> "获取模型"
                            else -> "重新获取"
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (fetchError.isNotEmpty()) {
                Text(
                    text = fetchError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            OutlinedTextField(
                value = modelsText,
                onValueChange = { modelsText = it },
                label = { Text("模型 id") },
                placeholder = { Text("一行一个；也可以点右上角获取") },
                minLines = 3,
                supportingText = { Text("已填 ${parsedModels.size} 个") },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        SectionCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { advanced = !advanced },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "高级",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (advanced) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (advanced) "收起" else "展开",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (advanced) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { prefixOverride = it },
                    label = { Text("模型前缀") },
                    singleLine = true,
                    supportingText = {
                        Text(
                            text = if (normalizedKey.isEmpty()) {
                                "修改名称时自动生成前缀，也可手动填写"
                            } else {
                                val sample = parsedModels.firstOrNull() ?: "<模型名>"
                                "模型对外 ID：custom:$normalizedKey/$sample\n修改名称时自动更新前缀"
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (derived.isNotEmpty() && derived != normalizedKey) {
                    OutlineActionButton("按当前名称重新生成") { prefixOverride = derived }
                }
                if (existing != null && normalizedKey != existing.modelPrefix) {
                    Text("保存后请在外部客户端刷新模型列表，重新选择新 ID。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        SectionCard {
            if (error.isNotEmpty()) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(
                onClick = {
                    error = when {
                        name.isBlank() -> "请填写名称"
                        baseUrlValue.isEmpty() -> "请填写接口地址"
                        firstKey.isEmpty() -> "请填写 API Key"
                        parsedModels.isEmpty() -> "至少填一个模型 id，或点「获取模型」"
                        normalizedKey.isEmpty() -> "请在「高级」中填写含中文、字母或数字的模型前缀"
                        CustomProviderConfig.prefixTaken(providers, existing?.key, normalizedKey) ->
                            "前缀「$normalizedKey」已被占用，请修改名称或在「高级」中更换前缀"
                        else -> ""
                    }
                    if (error.isEmpty()) {
                        onSave(
                            CustomProviderConfig(
                                key = existing?.key ?: normalizedKey,
                                modelPrefix = normalizedKey,
                                name = name.trim(),
                                baseUrl = baseUrlValue,
                                keepBasePath = keepBasePath,
                                apiKeys = apiKeysText.lines(),
                                models = parsedModels,
                                catalogExtra = if (CustomProvider.normalizeBaseUrl(extrasUrl, keepBasePath) == normalizedBase) extras.filterKeys { it in parsedModels } else emptyMap(),
                                protocol = protocol,
                                userAgent = userAgent.trim(),
                                streamOnly = CustomProviderConfig.optionValue(streamOnly, "streamOnly"),
                                originator = CustomProviderConfig.optionValue(originator, "header.originator"),
                            ),
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (existing == null) "保存并启用" else "保存")
            }
            if (existing != null && onDelete != null) {
                OutlineActionButton("删除该供应商") { onDelete(existing.key) }
            }
        }
    }

    fetched?.let { list ->
        MultiSelectSheet(
            title = "选择模型",
            subtitle = "共拉到 ${list.size} 个",
            items = list,
            keyOf = { it },
            labelOf = { it },
            emptyHint = "上游没有返回模型",
            confirmLabel = { count -> "保存 $count 个" },
            onDismiss = { fetched = null },
            onConfirm = { selected ->
                modelsText = selected.joinToString("\n")
                fetched = null
            },
            preselected = remember(list) { existing?.models.orEmpty().toSet() },
        )
    }
}
