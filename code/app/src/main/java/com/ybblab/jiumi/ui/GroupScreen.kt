// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import com.ybblab.jiumi.MonitorController.Range
import com.ybblab.jiumi.data.LogEntry
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ybblab.jiumi.MonitorController
import com.ybblab.jiumi.R
import androidx.compose.foundation.layout.fillMaxWidth

/** One kind of data over the chosen range, as a timeline of its records across apps. */
@Composable
internal fun GroupScreen(
    controller: MonitorController,
    labels: AppLabels,
    groupId: String,
    timelineSnapshot: TimelineSnapshot<LogEntry>,
    onBack: () -> Unit,
    onOpenLog: (LogEntry) -> Unit
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val ledger = state.ledger
    val title = groupName(groupId)
    val routineKinds = ledger?.routineKinds.orEmpty()
    val routineKeys = remember(ledger) { ledger?.apps.orEmpty().filter { it.kind.id in routineKinds }.map { it.key }.toSet() }
    val list = rememberLazyListState()
    val restoringScroll = remember { list.firstVisibleItemIndex > 0 }
    val toggled = rememberToggledDays(groupId, state.range)
    val timeline = if (ledger == null) null else {
        rememberTimeline(controller, ledger.timelineSource, state.shownRange to groupId, list, timelineSnapshot) {
            categoryOf(it.item)?.let(ledger.groupOf::get) == groupId
        }
    }
    val days = rememberTimelineDays(timeline?.days.orEmpty(), toggled.value)

    SubScreen(title, onBack) { padding ->
        if (timeline == null && timelineSnapshot.index == null && restoringScroll) return@SubScreen
        Box(Modifier.fillMaxSize().padding(padding)) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp)
        ) {
            item {
                Segmented(
                    Range.entries.map { rangeLabel(it, state.session) },
                    selected = state.range.ordinal,
                    onSelect = { controller.setRange(Range.entries[it]) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            // Each row names the app and what it did; the app's own page holds its summary.
            if (timeline?.days?.isEmpty() == true) item { Column(Modifier.padding(top = 24.dp)) { EmptyCard(stringResource(R.string.record_empty_running)) } }
            timelineItems(days, timeline?.records, "group", toggled::toggle) { entry, first, last ->
                LogRow(entry.item, entry.key in routineKeys, recordIcon(entry.item, ledger?.groupOf.orEmpty(), ledger?.groupIcons.orEmpty()),
                    app = entry.key to labels, first = first, last = last, onClick = { onOpenLog(entry) })
            }
        }
        TimelineScrubber(list, days, Modifier.align(Alignment.CenterEnd).padding(vertical = 16.dp))
        }
    }
}
