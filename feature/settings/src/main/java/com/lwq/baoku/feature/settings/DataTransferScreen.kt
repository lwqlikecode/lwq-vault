package com.lwq.baoku.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.lwq.baoku.core.designsystem.navigation.LocalBottomBarInset

/**
 * Full-screen import / export page, pushed from the settings hub's single 导入导出 row.
 *
 * Kept as a second-level page rather than four rows on the hub: the SAF pickers are rare,
 * one-shot actions, while the hub is a directory. The page itself only owns the chrome -
 * [DataTransferSection] keeps every launcher, the IO and the result sheet unchanged.
 */
@Composable
internal fun DataTransferScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        SettingsPageHeader(title = "导入导出", onBack = onBack)

        Spacer(Modifier.height(14.dp))
        DataTransferSection()

        Spacer(Modifier.height(LocalBottomBarInset.current + 16.dp))
    }
}
