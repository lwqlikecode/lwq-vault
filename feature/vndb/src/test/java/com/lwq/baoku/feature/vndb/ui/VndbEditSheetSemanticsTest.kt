package com.lwq.baoku.feature.vndb.ui

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import com.lwq.baoku.core.designsystem.LwqSkin
import com.lwq.baoku.core.designsystem.LwqTheme
import com.lwq.baoku.core.designsystem.LwqThemeMode
import com.lwq.baoku.feature.vndb.api.LabelTable
import com.lwq.baoku.feature.vndb.api.ListBaseline
import com.lwq.baoku.feature.vndb.api.ListLabel
import com.lwq.baoku.feature.vndb.api.UserLabel
import com.lwq.baoku.feature.vndb.api.VndbError
import com.lwq.baoku.feature.vndb.domain.EditEvent
import com.lwq.baoku.feature.vndb.domain.EditState
import com.lwq.baoku.feature.vndb.domain.FavoriteDraft
import com.lwq.baoku.feature.vndb.domain.reduceEdit
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * Drives the real sheet in a Robolectric ComposeView/Dialog and reads the merged semantics tree,
 * so disabled label controls are checked at the same node TalkBack would focus.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VndbEditSheetSemanticsTest {
    private val table = LabelTable(
        listOf(
            UserLabel(1, "Playing", false),
            UserLabel(2, "Finished", false),
            UserLabel(3, "Wishlist", false),
            UserLabel(7, "Voted", false),
            UserLabel(5, "Favorite", false),
            UserLabel(99, "Memo", false),
        ),
    )
    private val baseline = ListBaseline(
        id = "v17",
        vote = 85,
        labels = listOf(ListLabel(1, "Playing"), ListLabel(5, "Favorite")),
        lastmod = 1,
        voted = 2,
    )
    private val draft = FavoriteDraft(statusId = 1, otherIds = setOf(5), voteText = "9.0")
    private val expectedRadioStates = linkedMapOf(
        "Playing" to ToggleableState.On,
        "Finished" to ToggleableState.Off,
        "Wishlist" to ToggleableState.Off,
    )
    private val expectedCheckStates = linkedMapOf(
        "Favorite" to ToggleableState.On,
        "Memo" to ToggleableState.Off,
    )

    private inner class Harness(initial: EditState) {
        private val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val state: MutableState<EditState> = mutableStateOf(initial)
        val skin: MutableState<LwqSkin> = mutableStateOf(LwqSkin.Material3)
        val draftChanges = mutableListOf<FavoriteDraft>()
        var saves = 0
        var retries = 0
        var dismisses = 0

        init {
            val activity = controller.get()
            val view = ComposeView(activity)
            activity.setContentView(view)
            view.setContent {
                LwqTheme(skin = skin.value, themeMode = LwqThemeMode.Light) {
                    VndbEditSheet(
                        visible = true,
                        state = state.value,
                        baseline = baseline,
                        table = table,
                        onDraftChanged = {
                            draftChanges += it
                            state.value = reduceEdit(state.value, EditEvent.DraftChanged(it))
                        },
                        onSave = { saves++ },
                        onRetryRead = { retries++ },
                        onDismiss = { dismisses++ },
                        onExited = {},
                    )
                }
            }
            idle()
        }

        fun nodes(): List<SemanticsNode> {
            val roots = mutableListOf<ViewRootForTest>()
            fun walk(v: View) {
                if (v is ViewRootForTest) roots += v
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(controller.get().window.decorView)
            ShadowDialog.getShownDialogs().forEach { dialog ->
                dialog.window?.decorView?.let { walk(it) }
            }
            return roots.flatMap { allNodes(it.semanticsOwner.rootSemanticsNode) }
        }

        fun button(label: String): SemanticsNode? = nodes().firstOrNull { node ->
            node.labels().any { it == label } &&
                (
                    node.config.getOrNull(SemanticsProperties.Role) == Role.Button ||
                        node.actions().isNotEmpty() ||
                        SemanticsProperties.Disabled in node.config
                    )
        }
    }

    private fun idle() {
        val main = shadowOf(Looper.getMainLooper())
        repeat(40) {
            main.idle()
            main.idleFor(Duration.ofMillis(16))
        }
        main.idle()
    }

    private fun allNodes(node: SemanticsNode): List<SemanticsNode> =
        listOf(node) + node.children.flatMap { allNodes(it) }

    private fun SemanticsNode.labels(): List<String> {
        val texts = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        val descriptions = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        return texts + descriptions
    }

    private fun SemanticsNode.actions(): List<String> = buildList {
        if (SemanticsActions.OnClick in config) add("OnClick")
        if (SemanticsActions.OnLongClick in config) add("OnLongClick")
        if (SemanticsActions.SetProgress in config) add("SetProgress")
    }

    private fun SemanticsNode.isControlLike(): Boolean {
        val role = config.getOrNull(SemanticsProperties.Role)
        return actions().isNotEmpty() ||
            config.getOrNull(SemanticsProperties.ToggleableState) != null ||
            role == Role.RadioButton ||
            role == Role.Checkbox ||
            role == Role.Switch ||
            SemanticsProperties.Disabled in config
    }

    private fun SemanticsNode.describe(): String =
        "id=$id labels=${labels()} actions=${actions()} disabled=${SemanticsProperties.Disabled in config} " +
            "role=${config.getOrNull(SemanticsProperties.Role)} toggle=${config.getOrNull(SemanticsProperties.ToggleableState)} " +
            "bounds=${boundsInRoot}"

    private fun Rect.contains(inner: Rect): Boolean =
        left <= inner.left + 0.5f && top <= inner.top + 0.5f &&
            inner.right <= right + 0.5f && inner.bottom <= bottom + 0.5f

    private fun Rect.area(): Float = (right - left) * (bottom - top)

    private fun click(node: SemanticsNode): Boolean =
        node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true

    private fun attemptActions(node: SemanticsNode) {
        node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
        node.config.getOrNull(SemanticsActions.OnLongClick)?.action?.invoke()
    }

    private fun assertDisabledForEachSkin(state: EditState, stateName: String) {
        val h = Harness(state)
        for (skin in LwqSkin.entries) {
            h.skin.value = skin
            idle()
            assertLabelControlsDisabled(h, stateName, skin)
        }
        assertEquals("$stateName: 尝试点击禁用标签后草稿必须保持不变", emptyList<FavoriteDraft>(), h.draftChanges)
        assertEquals("$stateName: 尝试点击禁用标签后状态必须保持不变", state, h.state.value)
    }

    private fun assertLabelControlsDisabled(h: Harness, stateName: String, skin: LwqSkin) {
        val context = "$stateName/$skin"
        val nodes = h.nodes()
        val violations = mutableListOf<String>()
        val expectations = expectedRadioStates.map { (label, toggled) ->
            Triple(label, Role.RadioButton, toggled)
        } + expectedCheckStates.map { (label, toggled) ->
            Triple(label, Role.Checkbox, toggled)
        }
        for ((label, role, toggled) in expectations) {
            val labeled = nodes.filter { label in it.labels() }
            if (labeled.isEmpty()) {
                violations += "$label 缺少可访问标签"
                continue
            }
            val controls = labeled.filter { it.isControlLike() }
            val control = controls.singleOrNull()
            if (control == null) {
                violations += "$label 期望恰好 1 个可定位控件，实际 ${controls.size}: ${controls.map { it.describe() }}"
            } else {
                if (SemanticsProperties.Disabled !in control.config) {
                    violations += "$label 缺少 Disabled 语义: ${control.describe()}"
                }
                if (control.config.getOrNull(SemanticsProperties.Role) != role) {
                    violations += "$label 角色应为 $role: ${control.describe()}"
                }
                if (control.config.getOrNull(SemanticsProperties.ToggleableState) != toggled) {
                    violations += "$label 选中/勾选状态应为 $toggled: ${control.describe()}"
                }
                val ownActions = control.actions()
                if (ownActions.isNotEmpty()) {
                    violations += "$label 控件节点仍暴露动作 $ownActions: ${control.describe()}"
                }
            }
            // 同一行内未带标签的内部控件也必须没有动作；没有可定位控件时用标签带定位整行。
            val anchors = labeled + listOfNotNull(control)
            val bandTop = anchors.minOf { it.boundsInRoot.top } - if (control == null) 16f else 0f
            val bandBottom = anchors.maxOf { it.boundsInRoot.bottom } + if (control == null) 16f else 0f
            val rowActions = nodes.filter { other ->
                other.id != control?.id &&
                    other.actions().isNotEmpty() &&
                    other.boundsInRoot.top >= bandTop &&
                    other.boundsInRoot.bottom <= bandBottom
            }
            if (rowActions.isNotEmpty()) {
                violations += "$label 同行仍有可执行节点: ${rowActions.map { it.describe() }}"
            }
            for (node in listOfNotNull(control) + rowActions) attemptActions(node)
        }
        idle()
        assertEquals("$context 禁用控件语义违规: $violations", emptyList<String>(), violations)
    }

    private fun assertButtonDisabled(node: SemanticsNode?, label: String, context: String) {
        assertNotNull("$context: 找不到按钮 $label", node)
        node!!
        assertTrue("$context: $label 应带 Disabled 语义，实际 ${node.describe()}", SemanticsProperties.Disabled in node.config)
    }

    private fun assertButtonEnabled(node: SemanticsNode?, label: String, context: String) {
        assertNotNull("$context: 找不到按钮 $label", node)
        node!!
        assertFalse("$context: $label 不应为禁用，实际 ${node.describe()}", SemanticsProperties.Disabled in node.config)
        assertTrue("$context: $label 应暴露 OnClick，实际 ${node.describe()}", SemanticsActions.OnClick in node.config)
    }

    private fun Harness.enabledRow(label: String): SemanticsNode =
        nodes().single { node ->
            label in node.labels() &&
                node.actions().isNotEmpty() &&
                node.config.getOrNull(SemanticsProperties.Role) != Role.RadioButton
        }

    private fun Harness.radioControl(label: String): SemanticsNode {
        val row = enabledRow(label)
        return nodes().single { node ->
            node.id != row.id &&
                node.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton &&
                row.boundsInRoot.contains(node.boundsInRoot)
        }
    }

    private fun Harness.checkControl(label: String): SemanticsNode {
        val row = enabledRow(label)
        return nodes()
            .filter { node ->
                node.id != row.id &&
                    node.actions().isNotEmpty() &&
                    row.boundsInRoot.contains(node.boundsInRoot)
            }
            .minByOrNull { it.boundsInRoot.area() }
            ?: error("找不到 $label 对应的勾选控件")
    }

    private fun assertLabelControlsEnabled(h: Harness, context: String) {
        for (label in expectedRadioStates.keys) {
            val row = h.enabledRow(label)
            assertFalse("$context: 状态 $label 行不应禁用", SemanticsProperties.Disabled in row.config)
            val radio = h.radioControl(label)
            assertFalse("$context: 状态 $label 单选按钮不应禁用", SemanticsProperties.Disabled in radio.config)
            assertTrue("$context: 状态 $label 单选按钮应可点击", SemanticsActions.OnClick in radio.config)
        }
        for (label in expectedCheckStates.keys) {
            val row = h.enabledRow(label)
            assertFalse("$context: 标签 $label 行不应禁用", SemanticsProperties.Disabled in row.config)
            val check = h.checkControl(label)
            assertFalse("$context: 标签 $label 勾选控件不应禁用", SemanticsProperties.Disabled in check.config)
            assertTrue("$context: 标签 $label 勾选控件应可点击", SemanticsActions.OnClick in check.config)
        }
    }

    @Test
    fun savingDisablesStatusRadiosAndOtherLabelChecks() {
        assertDisabledForEachSkin(EditState.Saving(draft), "Saving")
    }

    @Test
    fun rereadingDisablesStatusRadiosAndOtherLabelChecks() {
        assertDisabledForEachSkin(EditState.Rereading(draft), "Rereading")
    }

    @Test
    fun refreshFailedDisablesStatusRadiosAndOtherLabelChecks() {
        assertDisabledForEachSkin(EditState.RefreshFailed(draft), "RefreshFailed")
    }

    @Test
    fun savingAndRereadingKeepCloseAndSaveDisabled() {
        val h = Harness(EditState.Saving(draft))
        for (state in listOf(EditState.Saving(draft), EditState.Rereading(draft))) {
            for (skin in LwqSkin.entries) {
                h.state.value = state
                h.skin.value = skin
                idle()
                val context = "$state/$skin"
                val close = h.button("关闭")
                val save = h.button("保存中…")
                assertButtonDisabled(close, "关闭", context)
                assertButtonDisabled(save, "保存中…", context)
                assertNull("$context: 不应出现重新读取按钮", h.button("重新读取"))
                idle()
            }
        }
        assertEquals("Saving/Rereading 下关闭回调未触发", 0, h.dismisses)
        assertEquals("Saving/Rereading 下保存回调未触发", 0, h.saves)
    }

    @Test
    fun refreshFailedKeepsRetryReadAndCloseAvailableWhileSavingStaysDisabled() {
        val state = EditState.RefreshFailed(draft)
        val h = Harness(state)
        for (skin in LwqSkin.entries) {
            h.skin.value = skin
            idle()
            val context = "RefreshFailed/$skin"
            val close = h.button("关闭")
            val save = h.button("保存")
            val retry = h.button("重新读取")
            assertButtonEnabled(close, "关闭", context)
            assertButtonDisabled(save, "保存", context)
            assertButtonEnabled(retry, "重新读取", context)
            assertEquals("$context: 重新读取应可执行", true, click(retry!!))
            idle()
            assertEquals("$context: 关闭应可执行", true, click(close!!))
            idle()
        }
        assertEquals("RefreshFailed 下重新读取仍可用", LwqSkin.entries.size, h.retries)
        assertEquals("RefreshFailed 下关闭仍可用", LwqSkin.entries.size, h.dismisses)
        assertEquals("RefreshFailed 下保存保持禁用", 0, h.saves)
        assertEquals("RefreshFailed 下点击保存/重新读取/关闭不改变草稿", emptyList<FavoriteDraft>(), h.draftChanges)
        assertEquals(state, h.state.value)
    }

    @Test
    fun editingFailedAndAuthFailedKeepStatusRadiosAndOtherChecksUsable() {
        val states = listOf(
            EditState.Editing(draft),
            EditState.Failed(draft, VndbError.HttpFailure(500)),
            EditState.AuthFailed(draft, VndbError.Unauthorized),
        )
        val h = Harness(states.first())
        for (skin in LwqSkin.entries) {
            for (state in states) {
                h.state.value = state
                h.skin.value = skin
                h.draftChanges.clear()
                idle()
                val context = "${state::class.simpleName}/$skin"
                assertLabelControlsEnabled(h, context)
                val close = h.button("关闭")
                val save = h.button("保存")
                assertButtonEnabled(close, "关闭", context)
                assertButtonEnabled(save, "保存", context)
                assertNull("$context: 不应出现重新读取按钮", h.button("重新读取"))

                val savesBefore = h.saves
                assertEquals("$context: 保存按钮应可执行", true, click(save!!))
                idle()
                assertEquals("$context: 保存回调应触发", savesBefore + 1, h.saves)

                val radio = h.radioControl("Finished")
                assertFalse("$context: Finished 单选不应禁用", SemanticsProperties.Disabled in radio.config)
                assertEquals("$context: 点击 Finished 单选", true, click(radio))
                idle()
                assertEquals("$context: 单选点击应更新 statusId", 2, h.draftChanges.last().statusId)
                assertTrue("$context: 编辑后状态回到 Editing", h.state.value is EditState.Editing)

                val favorite = h.checkControl("Favorite")
                assertFalse("$context: Favorite 勾选不应禁用", SemanticsProperties.Disabled in favorite.config)
                assertEquals("$context: 点击已勾选标签应取消勾选", true, click(favorite))
                idle()
                assertEquals("$context: 取消 Favorite 后 otherIds 为空", emptySet<Int>(), h.draftChanges.last().otherIds)

                val memo = h.checkControl("Memo")
                assertFalse("$context: Memo 勾选不应禁用", SemanticsProperties.Disabled in memo.config)
                assertEquals("$context: 点击未勾选标签应勾选", true, click(memo))
                idle()
                assertEquals("$context: 勾选 Memo 后 otherIds 应包含 99", setOf(99), h.draftChanges.last().otherIds)

                val dismissesBefore = h.dismisses
                assertEquals("$context: 关闭按钮应可执行", true, click(h.button("关闭")!!))
                idle()
                assertEquals("$context: 关闭回调应触发", dismissesBefore + 1, h.dismisses)
            }
        }
    }
}
