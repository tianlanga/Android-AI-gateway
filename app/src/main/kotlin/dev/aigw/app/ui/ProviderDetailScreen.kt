package dev.aigw.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.google.gson.JsonObject
import dev.aigw.app.ui.providers.ProviderUiActions
import dev.aigw.app.ui.providers.ProviderUiRegistry
import dev.aigw.core.provider.ProviderCapability
/**
 * 供应商详情：登录入口 + 账号列表 + 专属设置。
 *
 * 账号卡片里的「专属信息区」由该供应商自己的 UI 组件渲染（[ProviderUiRegistry]），
 * 所以这里不需要认识设备指纹、签到、兑换码这些概念。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProviderDetailScreen(
    providerId: String,
    state: AppUiState,
    viewModel: AppViewModel,
    onBack: () -> Unit,
    onEditCustom: (String) -> Unit,
) {
    val ui = remember(providerId) { ProviderUiRegistry.require(providerId) }
    val info = state.providerOf(providerId)
    val accounts = state.accountsOf(providerId)

    // 内嵌网页登录（LongCat / Today 这类「凭证即 Cookie」的上游）：
    // 记住这次是给哪个供应商登录 —— Activity 回调只会带回 Cookie，不带 providerId。
    val context = LocalContext.current
    var pendingCookieProvider by remember { mutableStateOf("") }
    // 页内积分（搭子）：记住这次是给哪个供应商执行的
    val cookieLogin = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            pendingCookieProvider = ""
            return@rememberLauncherForActivityResult
        }
        val cookie = result.data?.getStringExtra(CookieLoginActivity.EXTRA_RESULT_COOKIE).orEmpty()
        val target = pendingCookieProvider
        if (cookie.isNotEmpty() && target.isNotEmpty()) {
            // 页内换票模式回来的是整份凭证 JSON（cookie + token + 过期时间），原样交给供应商；
            // 其余上游回来的还是裸 cookie 串，按老样子包一层。
            val json = if (cookie.trimStart().startsWith("{")) cookie
            else JsonObject().apply { addProperty("cookie", cookie) }.toString()
            viewModel.importCredentials(target, json)
        }
        pendingCookieProvider = ""
    }

    // 缓存回调集合：30+ 个 lambda 每次重组重建会让账号卡片永远无法跳过重组。
    // creditPacks/taskLists 随 state 变化，用 rememberUpdatedState 读取最新值。
    val creditPacks = rememberUpdatedState(state.creditPacks)
    val taskLists = rememberUpdatedState(state.taskLists)
    val pointsBills = rememberUpdatedState(state.pointsBills)
    val actions = remember(viewModel, providerId) {
        ProviderUiActions(
            // 登录一律交给系统浏览器：本机 WebView 渲染异常（整页缩放错乱、输入框文字镜像），
            // 网关会在本地临时监听回调端口接住登录结果。
            onWebLogin = { id, region -> viewModel.beginBrowserLogin(id, region) },
            onCookieLogin = { id, url, hosts, title, cookieName, settleUrls ->
                pendingCookieProvider = id
                val intent = Intent(context, CookieLoginActivity::class.java).apply {
                    putExtra(CookieLoginActivity.EXTRA_START_URL, url)
                    putExtra(CookieLoginActivity.EXTRA_COOKIE_HOSTS, hosts.toTypedArray())
                    putExtra(CookieLoginActivity.EXTRA_TITLE, title)
                    // 等关键会话 cookie 出现再完成（搭子的 bce-sessionid 在跳转链最后一跳）
                    if (cookieName.isNotEmpty()) {
                        putExtra(CookieLoginActivity.EXTRA_SUCCESS_COOKIE, cookieName)
                    }
                    // 跨域会话 cookie 必须真正访问那个域才会种下（bce 系要在 console 域）
                    if (settleUrls.isNotEmpty()) {
                        putExtra(CookieLoginActivity.EXTRA_SETTLE_URLS, settleUrls.toTypedArray())
                    }
                }
                cookieLogin.launch(intent)
            },
            onDesktopCookieLogin = { id, url, hosts, title, cookieName, settleUrls, tokenEndpoint, tokenPageUrl ->
                pendingCookieProvider = id
                val intent = Intent(context, CookieLoginActivity::class.java).apply {
                    putExtra(CookieLoginActivity.EXTRA_START_URL, url)
                    putExtra(CookieLoginActivity.EXTRA_COOKIE_HOSTS, hosts.toTypedArray())
                    putExtra(CookieLoginActivity.EXTRA_TITLE, title)
                    // 桌面 UA：Trae 国际版按 UA 拦「地区不开放」，桌面模式同网能进
                    putExtra(CookieLoginActivity.EXTRA_DESKTOP_UA, true)
                    if (cookieName.isNotEmpty()) {
                        putExtra(CookieLoginActivity.EXTRA_SUCCESS_COOKIE, cookieName)
                    }
                    if (settleUrls.isNotEmpty()) {
                        putExtra(CookieLoginActivity.EXTRA_SETTLE_URLS, settleUrls.toTypedArray())
                    }
                    // 页内换票：cookie 是 HttpOnly 的、导不出来，只能在页面里换
                    if (tokenEndpoint.isNotEmpty()) {
                        putExtra(CookieLoginActivity.EXTRA_TOKEN_ENDPOINT, tokenEndpoint)
                        putExtra(CookieLoginActivity.EXTRA_TOKEN_PAGE_URL, tokenPageUrl)
                    }
                }
                cookieLogin.launch(intent)
            },
            onDeviceLogin = { id, region -> viewModel.beginDeviceLogin(id, region) },
            onSmsLogin = { id, phone, code, ccode, onResult ->
                if (code.isEmpty()) {
                    viewModel.sendSmsCode(id, phone, ccode, onResult)
                } else {
                    viewModel.smsLogin(id, phone, code, ccode, onResult)
                }
            },
            onImport = { id, raw -> viewModel.importCredentials(id, raw) },
            onBatchImport = { id, raw, onePerLine -> viewModel.importCredentialsBatch(id, raw, onePerLine) },
            onAddCustomAccount = { id, nickname, apiKey, models -> viewModel.addCustomAccount(id, nickname, apiKey, models) },
            onRenameAccount = { id, uid, nickname -> viewModel.renameAccount(id, uid, nickname) },
            accountApiKeyOf = { id, uid -> viewModel.accountApiKey(id, uid) },
            customModelsOf = { id -> viewModel.customModels(id) },
            customBaseUrlOf = { id -> viewModel.customBaseUrl(id) },
            onFetchCustomModels = { baseUrl, apiKey, onResult ->
                viewModel.fetchCustomModels(providerId, baseUrl, apiKey, onResult)
            },
            onRefreshCredits = { id, uid -> viewModel.refreshCredits(id, uid) },
            onAction = { id, uid, action, payload -> viewModel.performAction(id, uid, action, payload) },
            onToggleAccount = { id, uid, enabled -> viewModel.setAccountEnabled(id, uid, enabled) },
            onRemoveAccount = { id, uid -> viewModel.removeAccount(id, uid) },
            onMoveAccountPriority = { id, uid, up -> viewModel.moveAccountPriority(id, uid, up) },
            onUpdateSecret = { id, uid, secret, notice ->
                viewModel.updateAccountSecret(id, uid, secret)
                viewModel.notice(notice)
            },
            deviceIdOf = { id, uid -> viewModel.deviceIdOf(id, uid) },
            regionOf = { id, uid -> viewModel.accountRegion(id, uid) },
            providerOptionOf = { id, key, fallback -> viewModel.providerOption(id, key, fallback) },
            onUpdateProviderOption = { id, key, value -> viewModel.updateProviderOption(id, key, value) },
            creditPacksOf = { id, uid ->
                creditPacks.value["$id/$uid"].orEmpty()
            },
            onLoadCreditPacks = { id, uid -> viewModel.loadCreditPacks(id, uid) },
            taskListOf = { id, uid -> taskLists.value["$id/$uid"] },
            onLoadTaskList = { id, uid -> viewModel.loadTaskList(id, uid) },
            pointsBillsOf = { id, uid -> pointsBills.value["$id/$uid"] },
            onLoadPointsBills = { id, uid -> viewModel.loadPointsBills(id, uid) },
            onRegenerateDeviceId = { id, uid -> viewModel.regenerateDeviceId(id, uid) },
            onSetDeviceId = { id, uid, value -> viewModel.setDeviceId(id, uid, value) },
            onNotice = { viewModel.notice(it) },
        )
    }

    // 供应商级设置（启停/默认模型）：engine 侧带缓存，读它不会每帧打盘
    val providerSettings = viewModel.providerSettings(providerId)
    var defaultModel by remember(providerSettings.defaultModel) {
        mutableStateOf(providerSettings.defaultModel)
    }
    val providerModels = remember(state.models, providerId) {
        state.models.filter { it.providerId == providerId }
    }

    PageScaffold(
        title = info?.displayName ?: providerId,
        subtitle = "${accounts.size} 个账号 · 可用 ${accounts.count { it.usable }}",
        leading = {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .clickable(onClick = onBack)
                    .padding(6.dp),
            )
        },
        actions = {
            if (providerId.startsWith(ProviderUiRegistry.CUSTOM_PREFIX)) {
                Icon(
                    Icons.Filled.Edit,
                    contentDescription = "编辑供应商",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { onEditCustom(providerId) }
                        .padding(6.dp),
                )
            }
        },
    ) {
        BatchOutcomeHost(state.batchOutcome?.takeIf { it.healthProviderId == providerId }) {
            viewModel.dismissBatchOutcome()
        }
        if (accounts.isNotEmpty()) {
            var bulk by remember(providerId) { mutableStateOf<Boolean?>(null) }
            bulk?.let { enable ->
                val label = if (enable) "全部启用" else "全部停用"
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { bulk = null },
                    title = { Text("$label（${accounts.size} 个账号）？") },
                    text = { Text(if (enable) "仅影响本供应商，包括自动停用的账号。凭证失效仍需重新登录。" else "本供应商所有账号都将停止参与新请求，不删除账号。") },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            bulk = null
                            viewModel.setAllAccountsEnabled(providerId, enable)
                        }) { Text(label) }
                    },
                    dismissButton = { androidx.compose.material3.TextButton(onClick = { bulk = null }) { Text("取消") } },
                )
            }
            var confirmCheck by remember(providerId) { mutableStateOf(false) }
            var onlyPassed by remember(providerId) { mutableStateOf(true) }
            val suggested = defaultModel.ifBlank { providerModels.firstOrNull()?.model?.id.orEmpty() }
            var checkModel by remember(providerId) { mutableStateOf("") }
            SectionCard {
                if (state.batchProgress == null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) { OutlineActionButton("全部启用") { bulk = true } }
                        Column(Modifier.weight(1f)) { OutlineActionButton("全部停用") { bulk = false } }
                    }
                    if (!providerSettings.enabled) {
                        Text("供应商总开关已关闭，请在下方供应商设置中另行启用。")
                    }
                    OutlineActionButton("手动测活（${accounts.size} 个账号）") {
                        checkModel = suggested
                        confirmCheck = true
                    }
                } else {
                    Text("检查进度：${state.batchProgress.done} / ${state.batchProgress.total}")
                }
                Text("先查余额，余额未知时才测试模型。", style = MaterialTheme.typography.bodySmall)
            }
            if (confirmCheck) {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirmCheck = false },
                    title = { Text("确认测活并调整开关？") },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text("检查本供应商的全部账号，含已停用的账号。通过后开启，明确失败则停用。余额未知时会调用测试模型，可能消耗额度。")
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("仅启用本次通过的账号", modifier = Modifier.weight(1f))
                                Switch(checked = onlyPassed, onCheckedChange = { onlyPassed = it })
                            }
                            Text(
                                text = if (onlyPassed) {
                                    "限流、网络异常或模型不支持时也会停用。若全部未通过，将停用全部账号，可重新测活恢复。"
                                } else {
                                    "限流、网络异常或模型不支持时，标记为未判定，保留原开关。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (onlyPassed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = checkModel,
                                onValueChange = { checkModel = it },
                                label = { Text("测试模型（不带供应商前缀）") },
                                supportingText = { Text("留空使用默认模型或首个对话模型") },
                                singleLine = true,
                            )
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = {
                            confirmCheck = false
                            viewModel.checkProviderHealth(providerId, checkModel.trim(), onlyPassed)
                        }) { Text("开始测活") }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(onClick = { confirmCheck = false }) { Text("取消") }
                    },
                )
            }
        }

        // LoginEntry 自带卡片，这里不再包一层，避免双层卡片
        ui.LoginEntry(accounts, actions)
        if (providerId in setOf("raccoon", "trae", "codebuddy", "cline", "catpaw", "copilot", "chatgpt", "today", "longcat")) {
            CredentialBatchCard(providerId, state.busy.isNotEmpty()) { raw, onePerLine -> actions.onBatchImport(providerId, raw, onePerLine) }
        }

        // 账号列表由供应商组件自管（如 WorkBuddy 按国内外分区）时，不再重复渲染通用账号卡
        if (accounts.isNotEmpty() && !ui.managesOwnAccounts) {
            SectionCard(enterIndex = 0) {
                SectionLabel("账号")
                PagedAccountList(accounts, keyOf = { it.uid }) { pageIndex, account ->
                    AccountRow(account, ui, actions, index = pageIndex)
                }
                // 只有声明了额度能力的供应商才有可刷的东西：其余点了只会弹「不支持额度刷新」
                if (info?.capabilities?.contains(ProviderCapability.CREDIT_REFRESH) == true) {
                    OutlineActionButton("刷新额度") { actions.onRefreshCredits(providerId, null) }
                }
            }
        }

        // Built-in providers only; custom provider keys are already editable.
        if (accounts.isNotEmpty() && !providerId.startsWith(ProviderUiRegistry.CUSTOM_PREFIX)) {
            SectionCard {
                SectionLabel("导出内置供应商账号凭证")
                Text("含登录凭证，仅复制到本机剪贴板。JSON 保留完整字段；Token 可能过期且不含刷新信息。不同供应商导入格式不同，完整迁移请使用账号备份。")
                PagedAccountList(accounts, keyOf = { it.uid }) { _, account ->
                    var pendingExport by remember(account.uid) { mutableStateOf<Boolean?>(null) }
                    Text(account.nickname.ifEmpty { account.uid })
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        LinkText("复制 JSON") { pendingExport = false }
                        LinkText("复制 Access Token") { pendingExport = true }
                    }
                    if (pendingExport != null) {
                        androidx.compose.material3.AlertDialog(
                            onDismissRequest = { pendingExport = null },
                            title = { Text("复制敏感凭证？") },
                            text = { Text("获得此内容的人可能使用你的账号。请仅粘贴到可信应用，不要发到群聊或公开平台。") },
                            confirmButton = {
                                androidx.compose.material3.TextButton(onClick = {
                                    viewModel.copyAccountCredential(providerId, account.uid, pendingExport == true)
                                    pendingExport = null
                                }) { Text("确认复制") }
                            },
                            dismissButton = {
                                androidx.compose.material3.TextButton(onClick = { pendingExport = null }) { Text("取消") }
                            },
                        )
                    }
                }
            }
        }

        // 供应商级设置：启停与默认模型。与页面末尾的「供应商专属设置」区分开，
        // 后者由各家 ProviderUi 按需实现（默认实现为空，7 家目前都没用上）。
        SectionCard {
            SectionLabel("供应商设置")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("启用该供应商")
                    Text(
                        text = "停用后不参与模型目录与路由（账号与登录状态保留）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = providerSettings.enabled,
                    onCheckedChange = { enabled ->
                        viewModel.updateProviderSettings(providerId, providerSettings.copy(enabled = enabled))
                    },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            OutlinedTextField(
                value = defaultModel,
                onValueChange = { defaultModel = it },
                label = { Text("默认模型") },
                supportingText = { Text("模型名不带 provider/ 前缀时用它；留空沿用供应商自己的默认") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (providerModels.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    providerModels.forEach { routed ->
                        ChoiceChip(
                            text = routed.model.id,
                            selected = defaultModel == routed.model.id,
                            onClick = { defaultModel = routed.model.id },
                        )
                    }
                }
            } else {
                Text(
                    text = "先到「模型」页刷新目录，就能从这里点选该供应商的模型。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlineActionButton("保存默认模型") {
                viewModel.updateProviderSettings(
                    providerId,
                    providerSettings.copy(defaultModel = defaultModel.trim()),
                )
                viewModel.notice("已保存默认模型")
            }
        }

        ui.SettingsSection(providerSettings) { updated ->
            viewModel.updateProviderSettings(providerId, updated)
        }
    }
}

@Composable
private fun AccountRow(
    account: dev.aigw.core.pool.AccountStatus,
    ui: dev.aigw.app.ui.providers.ProviderUi,
    actions: ProviderUiActions,
    index: Int,
) {
    AccountCardShell(
        account = account,
        providerId = account.providerId,
        actions = actions,
        modifier = Modifier.fillMaxWidth().staggeredAppear(index),
        extra = { ui.AccountExtra(account, actions) },
        footer = {
            var confirmRemove by remember { mutableStateOf(false) }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LinkText("删除账号") { confirmRemove = true }
            }
            if (confirmRemove) {
                ConfirmDestructiveDialog(
                    title = "删除账号「${account.nickname.ifEmpty { account.uid }}」？",
                    body = "本地保存的凭证会被清除，之后要重新登录才能再用这个账号。此操作不可撤销。",
                    onConfirm = { actions.onRemoveAccount(account.providerId, account.uid) },
                    onDismiss = { confirmRemove = false },
                )
            }
        },
    )
}

@Composable
private fun LinkText(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable(onClick = onClick),
    )
}
