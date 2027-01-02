/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.facebook.samples.litho.documentation.customlayout

import android.graphics.Typeface
import com.facebook.litho.Component
import com.facebook.litho.ComponentScope
import com.facebook.litho.KComponent
import com.facebook.litho.Layout
import com.facebook.litho.ResourcesScope
import com.facebook.litho.Style
import com.facebook.litho.annotations.ExperimentalLithoApi
import com.facebook.litho.core.height
import com.facebook.litho.core.padding
import com.facebook.litho.kotlin.widget.HorizontalScroll
import com.facebook.litho.kotlin.widget.Text
import com.facebook.litho.kotlin.widget.VerticalScroll
import com.facebook.litho.layout.LayoutProps
import com.facebook.litho.layout.get
import com.facebook.litho.layout.layoutProps
import com.facebook.rendercore.Dimen
import com.facebook.rendercore.SizeConstraints
import com.facebook.rendercore.dp
import com.facebook.rendercore.stringRes
import com.facebook.samples.litho.R
import java.text.NumberFormat
import java.util.Currency

// start_example
/** Where a cell sits across its column in a [TableLayout], which it sets with [cellAlignment]. */
@OptIn(ExperimentalLithoApi::class)
enum class CellAlignment : LayoutProps {
  START,
  END,
}

/** Puts this cell of a [TableLayout] at the start or the end of its column. */
@OptIn(ExperimentalLithoApi::class)
fun Style.cellAlignment(alignment: CellAlignment): Style = layoutProps<CellAlignment>(alignment)

/**
 * Lays out [rows] of cells as a table: each column is as wide as its widest cell, and each row as
 * tall as its tallest, so every cell is measured once, at the size its content wants. A cell sits
 * at the start of its column unless it sets [cellAlignment], and at the top of its row. Rows may
 * have different numbers of cells; a missing cell leaves its place empty. The table is as large as
 * its cells and ignores the maximum width, so put it in a scrolling container when it may not fit.
 */
@OptIn(ExperimentalLithoApi::class)
class TableLayout(
    private val rows: List<List<Component>>,
    private val style: Style = Style,
) : KComponent() {
  override fun ComponentScope.render(): Component =
      Layout(rows.flatten(), style = style) { measurables, _ ->
        val columnCount = rows.maxOf { row -> row.size }
        // Every cell at the size its content wants: the table, not the cell, decides the widths.
        val placeables = measurables.map { cell -> cell.measure(SizeConstraints.Unspecified) }

        // Each cell's row and column, as the flattened list loses them.
        val cellRows = rows.flatMapIndexed { row, cells -> List(cells.size) { row } }
        val cellColumns = rows.flatMap { cells -> cells.indices }
        val columnWidths = IntArray(columnCount)
        val rowHeights = IntArray(rows.size)
        placeables.forEachIndexed { index, placeable ->
          val column = cellColumns[index]
          val row = cellRows[index]
          columnWidths[column] = maxOf(columnWidths[column], placeable.width)
          rowHeights[row] = maxOf(rowHeights[row], placeable.height)
        }
        val columnStarts = columnWidths.runningFold(0) { start, width -> start + width }
        val rowTops = rowHeights.runningFold(0) { top, height -> top + height }

        layout(width = columnStarts.last(), height = rowTops.last()) {
          placeables.forEachIndexed { index, placeable ->
            val column = cellColumns[index]
            val alignment = measurables[index][CellAlignment::class] ?: CellAlignment.START
            val slack =
                if (alignment == CellAlignment.END) columnWidths[column] - placeable.width else 0
            placeable.placeRelative(
                start = columnStarts[column] + slack,
                top = rowTops[cellRows[index]],
            )
          }
        }
      }
}

// end_example

/**
 * An order summary as a table, with a header row and an order total, in a box 240 dp high that
 * scrolls vertically and horizontally when the table doesn't fit.
 */
class TableLayoutExample : KComponent() {
  override fun ComponentScope.render(): Component {
    val price = NumberFormat.getCurrencyInstance().apply { currency = Currency.getInstance("GBP") }
    val header = listOf(
        HeaderCell(stringRes(R.string.custom_layout_table_item)),
        HeaderCell(stringRes(R.string.custom_layout_table_quantity), CellAlignment.END),
        HeaderCell(stringRes(R.string.custom_layout_table_price), CellAlignment.END),
        HeaderCell(stringRes(R.string.custom_layout_table_total), CellAlignment.END),
    )
    val lines = ORDER.map { (item, quantity, pence) ->
      listOf(
          Cell(item),
          Cell("$quantity", CellAlignment.END),
          Cell(price.format(pence / 100.0), CellAlignment.END),
          Cell(price.format(quantity * pence / 100.0), CellAlignment.END),
      )
    }
    val total = listOf(
        HeaderCell(stringRes(R.string.custom_layout_table_order_total)),
        Cell(""),
        Cell(""),
        HeaderCell(
            price.format(ORDER.sumOf { (_, quantity, pence) -> quantity * pence } / 100.0),
            CellAlignment.END,
        ),
    )
    // Fading edges show that there's more to scroll to.
    return VerticalScroll(
        nestedScrollingEnabled = true,
        verticalFadingEdgeEnabled = true,
        fadingEdgeLength = 24.dp,
        style = Style.height(240.dp),
    ) {
      HorizontalScroll(
          scrollbarEnabled = false,
          horizontalFadingEdgeEnabled = true,
          fadingEdgeLength = 24,
      ) {
        TableLayout(rows = listOf(header) + lines + listOf(total))
      }
    }
  }
}

/**
 * Item, quantity and unit price in pence: names of different lengths, so the item column must fit.
 */
private val ORDER: List<Triple<String, Int, Int>> = listOf(
    Triple("Cornish pasty", 2, 450),
    Triple("Full English breakfast", 1, 1295),
    Triple("Pot of Earl Grey", 2, 375),
    Triple("Cream tea for two", 1, 1250),
    Triple("Fish and chips", 1, 1450),
    Triple("Sticky toffee pudding", 2, 650),
    Triple("Elderflower pressé", 4, 295),
    Triple("Ploughman's lunch", 1, 1150),
)

private val CellPadding: Dimen = 6.dp

private fun ResourcesScope.Cell(
    text: String,
    alignment: CellAlignment = CellAlignment.START,
) = Text(
    text = text,
    textSize = CustomLayoutTheme.LabelSize,
    textColor = CustomLayoutTheme.TextPrimary,
    style = Style.padding(horizontal = CellPadding, vertical = 6.dp).cellAlignment(alignment),
)

private fun ResourcesScope.HeaderCell(
    text: String,
    alignment: CellAlignment = CellAlignment.START,
) = Text(
    text = text,
    textSize = CustomLayoutTheme.LabelSize,
    textColor = CustomLayoutTheme.TextPrimary,
    textStyle = Typeface.BOLD,
    style = Style.padding(horizontal = CellPadding, vertical = 8.dp).cellAlignment(alignment),
)
