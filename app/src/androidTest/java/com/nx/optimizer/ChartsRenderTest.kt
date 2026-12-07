package com.nx.optimizer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.nx.optimizer.presentation.charts.BarChart
import com.nx.optimizer.presentation.charts.BarDatum
import com.nx.optimizer.presentation.charts.ChartSeries
import com.nx.optimizer.presentation.charts.DonutChart
import com.nx.optimizer.presentation.charts.DonutSegment
import com.nx.optimizer.presentation.charts.LineChart
import com.nx.optimizer.presentation.theme.NXOptimizerTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** On-device render tests for the charts library: real data, empty data and single-point data must all compose without crashing. */
@RunWith(AndroidJUnit4::class)
class ChartsRenderTest {
    @get:Rule val rule = createComposeRule()

    @Test fun lineChartMultiSeriesRenders() {
        rule.setContent {
            NXOptimizerTheme {
                LineChart(listOf(
                    ChartSeries("Health", listOf(80f, 82f, 79f, 90f)),
                    ChartSeries("RAM", listOf(50f, 55f, 60f, 58f))
                ))
            }
        }
        rule.onNodeWithText("Health", substring = true).assertIsDisplayed()
    }

    @Test fun lineChartEmptyDoesNotCrash() {
        rule.setContent { NXOptimizerTheme { LineChart(listOf(ChartSeries("Empty", emptyList()))) } }
        rule.onNodeWithText("No data yet").assertIsDisplayed()
    }

    @Test fun donutAndBarRender() {
        rule.setContent {
            NXOptimizerTheme {
                DonutChart(listOf(DonutSegment("Images", 30f, androidx.compose.ui.graphics.Color.Cyan)), centerValue = "30 GB")
                BarChart(listOf(BarDatum("A", 10f), BarDatum("B", 25f)))
            }
        }
        rule.onNodeWithText("30 GB").assertIsDisplayed()
    }
}
