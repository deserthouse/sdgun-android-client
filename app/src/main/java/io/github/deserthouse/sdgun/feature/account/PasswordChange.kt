package io.github.deserthouse.sdgun.feature.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.github.deserthouse.sdgun.core.model.MutationState
import io.github.deserthouse.sdgun.core.mutation.MutationKind
import io.github.deserthouse.sdgun.core.mutation.MutationRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 修改密码（批 6 ②，审查报告 §四十二）。按官方的两步走（jadx ChangePasswordActivity）：
 * 1. 给绑定的手机号发验证码：`changePswdPhoneCode`（POST 表单 country_code / phone）；
 * 2. 验证码 + 新密码：`changePassword`（POST 表单 phone / password = encryptPassword(新密码) / code）；成功即登出。
 * 这里是判法（纯函数，JVM 可测）+ 状态所有者 + 面板。
 */
object PasswordFlow {
    /** 站点配置 Index/config 的 country_code 只有一项：中国 86（2027-01-02 实取）。配置里多了别的国家再做区号选择 */
    const val COUNTRY_CODE = "86"

    const val CODE_SENT_TEXT = "验证码已发出，请查收短信"
    const val CODE_UNKNOWN_TEXT = "没有收到站方的明确答复"
    const val RESET_UNKNOWN_TEXT = "站方没有明确答复。请先用新密码登录试一下；登不上再用旧密码。"
    const val DONE_TEXT = "密码已修改，请用新密码重新登录"

    enum class Step { CODE, RESET }

    /** 手机号打码（官方同构：11 位 → 前 3 位 + **** + 后 4 位；别的位数留两头（各四分之一）、中间打星；太短的全打星） */
    fun mask(phone: String): String {
        if (phone.isEmpty()) return ""
        if (phone.length <= 4) return "*".repeat(phone.length)
        val head = if (phone.length == 11) 3 else minOf(3, phone.length / 4)
        val tail = if (phone.length == 11) 4 else minOf(4, phone.length / 4)
        return phone.take(head) + "*".repeat(phone.length - head - tail) + phone.takeLast(tail)
    }

    /** 用户自己填的手机号：只收数字，5 ~ 20 位；别的不收 */
    fun normalizePhone(raw: String): String? =
        raw.filter { it.isDigit() }.takeIf { it.length in 5..20 }

    fun codeParams(phone: String): Map<String, String> =
        mapOf("country_code" to COUNTRY_CODE, "phone" to phone)

    fun changeParams(phone: String, newPassword: String, code: String, encrypt: (String) -> String): Map<String, String> =
        mapOf("phone" to phone, "password" to encrypt(newPassword), "code" to code)

    /** 第一步按钮上的字 */
    fun codeButtonLabel(busy: Boolean): String = if (busy) "…" else "获取验证码"

    /** 第一步拦着不发的原因（null = 可以发）：资料里读到了手机号就不再要用户填；没读到要看自己填的对不对 */
    fun codeBlocker(phoneKnown: String?, typedPhone: String): String? =
        if (phoneKnown != null || normalizePhone(typedPhone) != null) null else "请输入绑定的手机号"

    /** 第二步拦着不提交的原因（null = 可以提交）。官方只查三样非空；这里多查一条「两遍一样」 */
    fun resetBlocker(code: String, password: String, again: String): String? = when {
        code.isBlank() -> "验证码没填"
        password.isEmpty() -> "新密码没填"
        password != again -> "两次输入的密码不一样"
        else -> null
    }

    /** 一次结果落定之后第一步的样子：停在哪一步、写什么、算不算「结果未知」 */
    data class CodeAfter(val step: Step, val text: String?, val unknown: Boolean, val error: Boolean)

    fun afterCode(state: MutationState): CodeAfter = when (state) {
        is MutationState.Confirmed -> CodeAfter(Step.RESET, CODE_SENT_TEXT, unknown = false, error = false)
        is MutationState.Rejected -> CodeAfter(Step.CODE, "验证码没有发出去：${state.reason}", unknown = false, error = true)
        // 没有明确答复：短信可能发了也可能没发——两条出路（「我已收到验证码」/「重新获取」）都由用户点
        is MutationState.OutcomeUnknown -> CodeAfter(Step.CODE, CODE_UNKNOWN_TEXT, unknown = true, error = false)
        // 请求在途时登出 / 换号：这一下作废
        MutationState.Draft -> CodeAfter(Step.CODE, null, unknown = false, error = false)
        else -> error("in flight: $state")
    }

    /** 第二段落定之后：[done] = 改成了（接着登出）；[unknown] = 结果未知（按钮锁住，引导去登录） */
    data class ResetAfter(val done: Boolean, val text: String?, val unknown: Boolean, val error: Boolean)

    fun afterReset(state: MutationState): ResetAfter = when (state) {
        is MutationState.Confirmed -> ResetAfter(true, DONE_TEXT, unknown = false, error = false)
        is MutationState.Rejected -> ResetAfter(false, "没有改成：${state.reason}", unknown = false, error = true)
        is MutationState.OutcomeUnknown -> ResetAfter(false, RESET_UNKNOWN_TEXT, unknown = true, error = false)
        MutationState.Draft -> ResetAfter(false, null, unknown = false, error = false)
        else -> error("in flight: $state")
    }
}

/**
 * 修改密码面板的状态所有者（JVM 可测）。[send] 发一次请求、回一个落定的结果（路由里接 MutationRunner.submit）；
 * [encrypt] 把新密码加密（生产 = SdApi.encryptPassword；测试 = 记录明文的假加密）。
 */
class PasswordOwner(
    private val scope: CoroutineScope,
    private val send: suspend (MutationRequest) -> MutationState,
    private val encrypt: (String) -> String,
    initialStep: PasswordFlow.Step = PasswordFlow.Step.CODE,
) {
    /** 资料里读到的手机号（全数字）；null = 没读到、或者还没读 */
    var phoneKnown by mutableStateOf<String?>(null)
        private set
    var phoneLoading by mutableStateOf(false)
        private set

    /** 资料里没有手机号时用户自己填的 */
    var typedPhone by mutableStateOf("")
    var code by mutableStateOf("")
    var password by mutableStateOf("")
    var again by mutableStateOf("")

    var step by mutableStateOf(initialStep)
        private set
    var busy by mutableStateOf(false)
        private set

    /** 按钮上面那一句（成功了是说明、失败了是原因） */
    var text by mutableStateOf<String?>(null)
        private set
    var textIsError by mutableStateOf(false)
        private set

    /** 第一步结果未知：面板上给「我已收到验证码」/「重新获取」 */
    var codeUnknown by mutableStateOf(false)
        private set

    /** 第二步结果未知：按钮锁住、给「去重新登录」 */
    var changeUnknown by mutableStateOf(false)
        private set

    /** 改成了：路由接着登出 */
    var done by mutableStateOf(false)
        private set

    /** 进面板时读资料里的手机号 */
    fun load(loader: suspend () -> String?) {
        if (phoneKnown != null || phoneLoading) return
        phoneLoading = true
        scope.launch {
            phoneKnown = loader()
            phoneLoading = false
        }
    }

    /** 发验证码要用的手机号：资料里的优先，其次自己填的（不合格 = null） */
    fun phone(): String? = phoneKnown ?: PasswordFlow.normalizePhone(typedPhone)

    /** 点「获取验证码」/「重新获取」。返回 false = 什么都没发 */
    fun sendCode(token: String): Boolean {
        if (busy || done || step != PasswordFlow.Step.CODE) return false
        val phone = phone() ?: return false
        if (PasswordFlow.codeBlocker(phoneKnown, typedPhone) != null) return false
        text = null
        textIsError = false
        codeUnknown = false
        busy = true
        val request = MutationRequest(MutationKind.PASSWORD_CODE_REQUEST, PasswordFlow.codeParams(phone), token)
        scope.launch { applyCode(send(request)) }
        return true
    }

    /** 第一步结果未知、用户说已经收到短信了：进第二步 */
    fun gotCodeAnyway() {
        if (!codeUnknown || busy) return
        codeUnknown = false
        text = null
        textIsError = false
        step = PasswordFlow.Step.RESET
    }

    internal fun applyCode(state: MutationState) {
        val a = PasswordFlow.afterCode(state)
        step = a.step
        text = a.text
        textIsError = a.error
        codeUnknown = a.unknown
        busy = false
    }

    /** 第二步现在拦着的原因（null = 可以提交） */
    fun resetBlocker(): String? = PasswordFlow.resetBlocker(code.trim(), password, again)

    /** 点「确认修改」。返回 false = 什么都没发（拦着、在途、结果未知、不是第二步） */
    fun submit(token: String): Boolean {
        if (busy || done || changeUnknown || step != PasswordFlow.Step.RESET) return false
        if (resetBlocker() != null) return false
        val phone = phone() ?: return false
        text = null
        textIsError = false
        busy = true
        val request = MutationRequest(
            MutationKind.PASSWORD_CHANGE,
            PasswordFlow.changeParams(phone, password, code.trim(), encrypt),
            token,
        )
        scope.launch { applyReset(send(request)) }
        return true
    }

    internal fun applyReset(state: MutationState) {
        val a = PasswordFlow.afterReset(state)
        text = a.text
        textIsError = a.error
        changeUnknown = a.unknown
        done = a.done
        busy = false
    }
}

/**
 * 修改密码面板：两步（发验证码 → 验证码 + 新密码）。键盘控制器在面板的内容里读（AGENTS §三.32：面板是单独的窗口）。
 * [onDone] = 改成了、或者用户在「结果未知」那一句下点了「去重新登录」——路由接着登出、回「我的」页。
 * 面板只认 [owner] 与 [token]：令牌在途时换了号，请求被 runner 作废（Draft），面板什么都不写。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordChangeSheet(owner: PasswordOwner, token: String, onDismiss: () -> Unit, onDone: () -> Unit) {
    LaunchedEffect(owner.done) { if (owner.done) onDone() }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        // 键盘控制器要在面板的内容里读（面板是单独的对话框窗口，在外面读到的是主窗口的）
        val keyboard = LocalSoftwareKeyboardController.current
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 24.dp)
                .testTag("password_sheet"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("修改密码", style = MaterialTheme.typography.titleMedium)
            when (owner.step) {
                PasswordFlow.Step.CODE -> PasswordCodeStep(owner, token)
                PasswordFlow.Step.RESET -> PasswordResetStep(
                    owner, token, onHideKeyboard = { keyboard?.hide() }, onRelogin = onDone,
                )
            }
        }
    }
}

@Composable
private fun PasswordCodeStep(owner: PasswordOwner, token: String) {
    val blocker = PasswordFlow.codeBlocker(owner.phoneKnown, owner.typedPhone)
    when {
        owner.phoneKnown != null -> Text(
            "验证码将发送到 ${PasswordFlow.mask(owner.phoneKnown!!)}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag("password_phone_masked"),
        )
        owner.phoneLoading -> Text(
            "正在读取绑定的手机号…",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("password_phone_loading"),
        )
        else -> OutlinedTextField(
            value = owner.typedPhone,
            onValueChange = { owner.typedPhone = it },
            label = { Text("绑定的手机号") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth().testTag("password_phone_input"),
        )
    }
    StatusLine(owner.text, owner.textIsError)
    Button(
        onClick = { owner.sendCode(token) },
        enabled = !owner.busy && blocker == null && !owner.codeUnknown,
        modifier = Modifier.fillMaxWidth().testTag("password_code_button"),
    ) { Text(PasswordFlow.codeButtonLabel(owner.busy)) }
    if (owner.codeUnknown) {
        Text(
            "没收到短信可以再发一次；已经收到了就接着往下。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(
                onClick = { owner.sendCode(token) },
                enabled = !owner.busy,
                modifier = Modifier.testTag("password_code_again"),
            ) { Text(if (owner.busy) "…" else "重新获取") }
            TextButton(onClick = { owner.gotCodeAnyway() }, modifier = Modifier.testTag("password_code_anyway")) { Text("我已收到验证码") }
        }
    }
}

@Composable
private fun PasswordResetStep(owner: PasswordOwner, token: String, onHideKeyboard: () -> Unit, onRelogin: () -> Unit) {
    var show by remember { mutableStateOf(false) }
    // 自己的一列：下面「去重新登录」靠右（align 要在 Column 的作用域里）
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = owner.code,
            onValueChange = { owner.code = it },
            label = { Text("验证码") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth().testTag("password_code_input"),
        )
        PasswordField(
            value = owner.password, onValueChange = { owner.password = it }, label = "新密码", show = show,
            onToggleShow = { show = !show }, tag = "password_new_input",
        )
        PasswordField(
            value = owner.again, onValueChange = { owner.again = it }, label = "再输一遍", show = show,
            onToggleShow = { show = !show }, tag = "password_again_input",
        )
        val blocker = owner.resetBlocker()
        if (blocker != null) {
            Text(
                blocker,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("password_blocker"),
            )
        }
        StatusLine(owner.text, owner.textIsError)
        Button(
            onClick = { onHideKeyboard(); owner.submit(token) },
            enabled = !owner.busy && !owner.changeUnknown && blocker == null,
            modifier = Modifier.fillMaxWidth().testTag("password_submit"),
        ) { Text(if (owner.busy) "…" else "确认修改") }
        if (owner.changeUnknown) {
            TextButton(
                onClick = { onHideKeyboard(); onRelogin() },
                modifier = Modifier.align(Alignment.End).testTag("password_relogin"),
            ) { Text("去重新登录") }
        }
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun PasswordField(
    value: String, onValueChange: (String) -> Unit, label: String, show: Boolean, onToggleShow: () -> Unit, tag: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        // 显示 / 隐藏：与登录页同一个做法（文字按钮）
        trailingIcon = {
            TextButton(onClick = onToggleShow, modifier = Modifier.testTag("${tag}_toggle")) {
                Text(if (show) "隐藏" else "显示")
            }
        },
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

@Composable
private fun StatusLine(text: String?, isError: Boolean) {
    if (text == null) return
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(if (isError) "password_error" else "password_note"),
    )
}
