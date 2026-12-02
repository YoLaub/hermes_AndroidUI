package com.example.hermes.budget.ui.upcoming

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.hermes.budget.OverviewState
import com.example.hermes.budget.R
import com.example.hermes.budget.UpcomingState
import com.example.hermes.budget.overview.Forecast
import com.example.hermes.budget.ui.Money
import com.example.hermes.budget.ui.theme.BudgetColors
import com.example.hermes.budget.ui.theme.BudgetType
import com.example.hermes.budget.upcoming.ForecastText

/** Screen 4 of spec §7: the 30-day forecast of the checking accounts. */
@Composable
fun UpcomingScreen(state: UpcomingState, onRetry: () -> Unit, onSettings: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.upcoming_title), style = BudgetType.PageTitle, modifier = Modifier.padding(top = 8.dp))
        val forecast = state.forecast
        when {
            state.problem != null -> Card {
                val (message, action) = when (state.problem) {
                    OverviewState.Problem.NoToken -> R.string.overview_no_token to R.string.overview_open_settings
                    OverviewState.Problem.TokenRejected -> R.string.overview_token_rejected to R.string.overview_open_settings
                    OverviewState.Problem.Network -> R.string.overview_network to R.string.overview_retry
                }
                Text(stringResource(message), style = BudgetType.Body)
                TextButton(onClick = if (state.problem == OverviewState.Problem.Network) onRetry else onSettings) {
                    Text(stringResource(action))
                }
            }
            forecast == null -> Box(Modifier.fillMaxWidth().padding(40.dp), Alignment.Center) {
                CircularProgressIndicator(color = BudgetColors.Accent)
            }
            else -> Content(forecast)
        }
    }
}

@Composable
private fun Content(forecast: Forecast) {
    Card {
        Text(ForecastText.endLabel(forecast), style = BudgetType.Secondary)
        Text(Money.format(forecast.endBalance, signed = false), style = BudgetType.KeyFigure)
        Text(
            ForecastText.alert(forecast),
            style = BudgetType.BodyStrong.copy(color = if (forecast.overdraft) BudgetColors.WarningText else BudgetColors.Positive),
            modifier = if (forecast.overdraft) Modifier.background(BudgetColors.WarningBackground, RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp) else Modifier,
        )
    }
    Card {
        Text(stringResource(R.string.upcoming_curve, forecast.days), style = BudgetType.BodyStrong)
        Curve(forecast)
        Row(Modifier.fillMaxWidth()) {
            Text(ForecastText.date(forecast.today), style = BudgetType.Small, modifier = Modifier.weight(1f))
            Text(ForecastText.date(forecast.series.last().date), style = BudgetType.Small)
        }
        Text(stringResource(R.string.upcoming_low_point, ForecastText.date(forecast.lowPoint.date),
            Money.format(forecast.lowPoint.balance, signed = false)), style = BudgetType.Small)
        Text(ForecastText.assumption(forecast), style = BudgetType.Small)
    }
    Card {
        Text(stringResource(R.string.upcoming_next), style = BudgetType.BodyStrong)
        if (forecast.upcoming.isEmpty()) Text(stringResource(R.string.upcoming_no_recurring), style = BudgetType.Secondary)
        forecast.upcoming.take(4).forEach { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.label, style = BudgetType.Body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ForecastText.date(item.date), style = BudgetType.Small)
                }
                Text(Money.format(item.amount), style = BudgetType.BodyStrong.copy(
                    color = if (item.amount < 0) BudgetColors.Negative else BudgetColors.Positive))
            }
        }
    }
    forecast.goals.firstOrNull { it.savedAmount < it.targetAmount }?.let { goal ->
        Card {
            Text(stringResource(R.string.upcoming_goal), style = BudgetType.BodyStrong)
            Row {
                Text(goal.name, style = BudgetType.Body, modifier = Modifier.weight(1f))
                Text("${Money.format(goal.savedAmount, signed = false)} / ${Money.format(goal.targetAmount, signed = false)}",
                    style = BudgetType.Small)
            }
            LinearProgressIndicator(progress = { (goal.savedAmount.toFloat() / goal.targetAmount.coerceAtLeast(1)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp), color = BudgetColors.Accent, trackColor = BudgetColors.Rule)
            goal.dueDate?.let { Text(stringResource(R.string.upcoming_goal_due, ForecastText.date(it)), style = BudgetType.Small) }
        }
    }
}

@Composable
private fun Curve(forecast: Forecast) {
    val values = forecast.series.map { it.balance.toFloat() }
    val low = minOf(values.minOrNull() ?: 0f, 0f)
    val high = values.maxOrNull() ?: 0f
    val lowIndex = forecast.series.indexOfFirst { it.date == forecast.lowPoint.date }
    Canvas(Modifier.fillMaxWidth().height(120.dp)) {
        if (values.size < 2) return@Canvas
        val range = (high - low).takeIf { it > 0f } ?: 1f
        fun x(i: Int) = size.width * i / (values.size - 1)
        fun y(v: Float) = size.height * 0.92f - (v - low) / range * size.height * 0.84f
        if (low < 0f) {
            drawLine(BudgetColors.Negative, Offset(0f, y(0f)), Offset(size.width, y(0f)), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        }
        val path = Path()
        values.forEachIndexed { i, v -> if (i == 0) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v)) }
        drawPath(path, BudgetColors.Accent, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        if (lowIndex >= 0) {
            val color = if (forecast.overdraft) BudgetColors.Negative else BudgetColors.Warning
            drawCircle(color, 5.dp.toPx(), Offset(x(lowIndex), y(values[lowIndex])))
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(BudgetColors.Surface, RoundedCornerShape(12.dp))
        .border(1.dp, BudgetColors.Rule, RoundedCornerShape(12.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
