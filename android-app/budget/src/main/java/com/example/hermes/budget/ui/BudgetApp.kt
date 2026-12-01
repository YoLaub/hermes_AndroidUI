package com.example.hermes.budget.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.example.hermes.budget.R
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType

/** The three tabs of spec §7. */
enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    Overview(R.string.tab_overview, Icons.Outlined.DonutLarge),
    Upcoming(R.string.tab_upcoming, Icons.Outlined.CalendarMonth),
    Agent(R.string.tab_agent, Icons.Outlined.ChatBubbleOutline),
}

@Composable
fun BudgetApp() {
    var tab by rememberSaveable { mutableStateOf(Tab.Agent) }
    Scaffold(
        containerColor = BudgetColors.Background,
        bottomBar = {
            NavigationBar(containerColor = BudgetColors.Surface) {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = { Icon(entry.icon, contentDescription = null) },
                        label = { Text(stringResource(entry.label), style = BudgetType.Small) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.coming_soon), style = BudgetType.Secondary)
        }
    }
}
