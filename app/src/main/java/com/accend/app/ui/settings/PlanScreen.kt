package com.accend.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.accend.app.AppConfig
import com.accend.app.data.db.ExerciseEntity
import com.accend.app.data.db.MuscleGroup
import com.accend.app.data.db.ProgressionLevel
import com.accend.app.data.db.TargetUnit
import com.accend.app.data.seed.SeedData
import com.accend.app.data.seed.SeedExerciseSpec
import com.accend.app.ui.components.AccendCard
import com.accend.app.ui.components.ConfirmActionDialog
import com.accend.app.ui.components.PrimaryWhiteButton
import com.accend.app.ui.components.SecondaryDarkButton
import com.accend.app.ui.components.SectionHeaderRow
import com.accend.app.ui.components.TacticalBadge
import com.accend.app.ui.components.TacticalCheckbox
import com.accend.app.ui.theme.AccendPalette
import com.accend.app.ui.theme.AccendThemeTokens
import com.accend.app.util.Format

data class PlanRowUi(
    val exercise: ExerciseEntity,
    val levelsCount: Int,
    val hasLogs: Boolean
)

data class PlanUiState(
    val exercisesByDay: Map<Int, List<PlanRowUi>> = emptyMap(),
    val expUsedByDay: Map<Int, Int> = emptyMap(),
    val todayDow: Int = 1
)

private val dayLabels = listOf("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT")

@Composable
fun TrainingPlanScreen(
    state: PlanUiState,
    onBack: () -> Unit,
    onAdd: (
        name: String,
        muscleGroup: MuscleGroup,
        unit: TargetUnit,
        sets: Int,
        targetReps: Int,
        days: List<Int>,
        expReward: Int,
        isCustom: Boolean,
        levels: List<ProgressionLevel>
    ) -> Unit,
    onUpdate: (
        id: Long,
        name: String,
        sets: Int,
        targetReps: Int,
        expReward: Int,
        levels: List<ProgressionLevel>?
    ) -> Unit,
    onArchiveOrDelete: (Long) -> Unit,
    onMove: (Long, Boolean) -> Unit,
    onResetDefault: () -> Unit
) {
    val c = AccendThemeTokens.colors
    var selectedDay by remember(state.todayDow) { mutableIntStateOf(state.todayDow) }
    var editing by remember { mutableStateOf<ExerciseEntity?>(null) }
    var sheetOpen by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<PlanRowUi?>(null) }
    var showResetConfirm by remember { mutableStateOf(false) }

    val rows = state.exercisesByDay[selectedDay].orEmpty()
    val expUsed = state.expUsedByDay[selectedDay] ?: 0
    val pool = AppConfig.DAILY_EXERCISE_EXP_POOL

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bgBase)
            .navigationBarsPadding()
    ) {
        // Top bar
        Column(modifier = Modifier.fillMaxWidth().background(c.bgBase).statusBarsPadding()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Back", tint = AccendPalette.AccentWhite)
                }
                Spacer(Modifier.width(4.dp))
                Column {
                    Text(
                        "TRAINING PLAN",
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                        color = AccendPalette.AccentWhite
                    )
                    Text(
                        "YOUR EXERCISES, DAYS & EXP SPLIT",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted
                    )
                }
            }
            HorizontalDivider(color = c.borderSubtle)
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Day chips Sun–Sat
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..7).forEach { dow ->
                    val selected = dow == selectedDay
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) AccendPalette.AccentWhite else c.surfaceInner)
                            .border(1.dp, if (selected) AccendPalette.AccentWhite else c.borderStrong, RoundedCornerShape(10.dp))
                            .clickable { selectedDay = dow }
                            .padding(vertical = 9.dp)
                            .testTag("plan_day_$dow"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            dayLabels[dow - 1],
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (selected) AccendPalette.OnAccentWhite else c.textSecondary
                        )
                    }
                }
            }

            // EXP pool meter
            AccendCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${dayLabels[selectedDay - 1]} EXP POOL",
                        style = MaterialTheme.typography.labelSmall,
                        color = c.textMuted
                    )
                    Text(
                        "$expUsed / $pool EXP",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = AccendPalette.AccentWhite,
                        modifier = Modifier.testTag("plan_pool_meter")
                    )
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { (expUsed.toFloat() / pool.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = AccendPalette.AccentWhite,
                    trackColor = c.surfaceHighlight,
                    strokeCap = StrokeCap.Round
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "Split the $pool EXP pool among this day's exercises (step 5). New exercises on a full pool earn practice-only 0 EXP.",
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textMuted
                )
            }

            SectionHeaderRow(
                title = "${dayLabels[selectedDay - 1]} EXERCISES",
                trailing = "${rows.size} / ${AppConfig.MAX_ACTIVE_EXERCISES_PER_DAY} ACTIVE"
            )

            if (rows.isEmpty()) {
                AccendCard(modifier = Modifier.testTag("plan_rest_day")) {
                    Text(
                        "Rest day",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = AccendPalette.AccentWhite
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "No exercises scheduled on ${dayLabels[selectedDay - 1]}. Rest days never count as a miss.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.textSecondary
                    )
                }
            } else {
                rows.forEachIndexed { index, row ->
                    val ex = row.exercise
                    val targetText = Format.exerciseTarget(ex.sets, ex.targetReps, ex.unit)
                    AccendCard(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("plan_row_${ex.id}")
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ex.name, style = MaterialTheme.typography.titleMedium, color = AccendPalette.AccentWhite)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = listOfNotNull(targetText.ifEmpty { null }, ex.muscleGroup.shortLabel).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = c.textMuted
                                )
                                if (row.levelsCount > 1) {
                                    Text(
                                        "Level ${ex.currentLevelIndex + 1} of ${row.levelsCount}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = c.textMuted
                                    )
                                }
                            }
                            TacticalBadge(text = "+${ex.expReward} EXP", contentColor = AccendPalette.AccentWhite)
                            Spacer(Modifier.width(2.dp))
                            IconButton(
                                onClick = { onMove(ex.id, true) },
                                enabled = index > 0,
                                modifier = Modifier.size(36.dp).testTag("plan_move_up_${ex.id}")
                            ) {
                                Icon(Icons.Outlined.KeyboardArrowUp, "Move up", tint = if (index > 0) c.textPrimary else c.textMuted)
                            }
                            IconButton(
                                onClick = { onMove(ex.id, false) },
                                enabled = index < rows.lastIndex,
                                modifier = Modifier.size(36.dp).testTag("plan_move_down_${ex.id}")
                            ) {
                                Icon(Icons.Outlined.KeyboardArrowDown, "Move down", tint = if (index < rows.lastIndex) c.textPrimary else c.textMuted)
                            }
                            IconButton(
                                onClick = { editing = ex; sheetOpen = true },
                                modifier = Modifier.size(36.dp).testTag("plan_edit_${ex.id}")
                            ) {
                                Icon(Icons.Outlined.Edit, "Edit exercise", tint = c.textPrimary)
                            }
                            IconButton(
                                onClick = { pendingRemove = row },
                                modifier = Modifier.size(36.dp).testTag("plan_remove_${ex.id}")
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, "Remove exercise", tint = c.danger)
                            }
                        }
                    }
                }
            }

            PrimaryWhiteButton(
                text = "+ ADD EXERCISE",
                icon = Icons.Outlined.Add,
                testTag = "plan_add_exercise",
                onClick = { editing = null; sheetOpen = true }
            )

            SecondaryDarkButton(
                text = "RESET TO DEFAULT PLAN",
                onClick = { showResetConfirm = true },
                modifier = Modifier.fillMaxWidth().testTag("plan_reset_button")
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (sheetOpen) {
        PlanExerciseSheet(
            initial = editing,
            selectedDay = selectedDay,
            state = state,
            onDismiss = { sheetOpen = false },
            onAdd = { name, mg, unit, sets, target, days, exp, isCustom, levels ->
                onAdd(name, mg, unit, sets, target, days, exp, isCustom, levels)
                sheetOpen = false
            },
            onUpdate = { id, name, sets, target, exp, levels ->
                onUpdate(id, name, sets, target, exp, levels)
                sheetOpen = false
            }
        )
    }

    pendingRemove?.let { row ->
        if (row.hasLogs) {
            ConfirmActionDialog(
                title = "Archive exercise?",
                body = "${row.exercise.name} has logged history, so it will be archived instead of deleted. It leaves your plan, its EXP returns to the pool, and past days keep their results.",
                confirmText = "ARCHIVE",
                onConfirm = {
                    onArchiveOrDelete(row.exercise.id)
                    pendingRemove = null
                },
                onDismiss = { pendingRemove = null }
            )
        } else {
            ConfirmActionDialog(
                title = "Delete exercise?",
                body = "${row.exercise.name} has no logged history and will be permanently deleted. Its EXP returns to the pool.",
                confirmText = "DELETE",
                isDanger = true,
                onConfirm = {
                    onArchiveOrDelete(row.exercise.id)
                    pendingRemove = null
                },
                onDismiss = { pendingRemove = null }
            )
        }
    }

    if (showResetConfirm) {
        ConfirmActionDialog(
            title = "Reset to default plan?",
            body = "All active exercises will be archived (logged history is kept) and the built-in weekly program will be restored with the default EXP split. Changes apply from today.",
            confirmText = "RESET PLAN",
            isDanger = true,
            onConfirm = {
                onResetDefault()
                showResetConfirm = false
            },
            onDismiss = { showResetConfirm = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PlanExerciseSheet(
    initial: ExerciseEntity?,
    selectedDay: Int,
    state: PlanUiState,
    onDismiss: () -> Unit,
    onAdd: (
        name: String,
        muscleGroup: MuscleGroup,
        unit: TargetUnit,
        sets: Int,
        targetReps: Int,
        days: List<Int>,
        expReward: Int,
        isCustom: Boolean,
        levels: List<ProgressionLevel>
    ) -> Unit,
    onUpdate: (
        id: Long,
        name: String,
        sets: Int,
        targetReps: Int,
        expReward: Int,
        levels: List<ProgressionLevel>?
    ) -> Unit
) {
    val c = AccendThemeTokens.colors
    val editing = initial != null
    val pool = AppConfig.DAILY_EXERCISE_EXP_POOL

    var useLibrary by remember(initial?.id) { mutableStateOf(!editing) }
    var librarySpec by remember(initial?.id) { mutableStateOf<SeedExerciseSpec?>(null) }
    var name by remember(initial?.id) { mutableStateOf(initial?.name ?: "") }
    var muscleGroup by remember(initial?.id) { mutableStateOf(initial?.muscleGroup ?: MuscleGroup.CHEST_PUSH) }
    var unit by remember(initial?.id) { mutableStateOf(initial?.unit?.takeIf { it in listOf(TargetUnit.REPS, TargetUnit.SECONDS, TargetUnit.MINUTES) } ?: TargetUnit.REPS) }
    var sets by remember(initial?.id) { mutableIntStateOf(initial?.sets ?: 1) }
    var targetText by remember(initial?.id) {
        mutableStateOf((initial?.targetReps ?: 10).toString())
    }
    var selectedDays by remember(initial?.id, selectedDay) {
        mutableStateOf(initial?.let { setOf(it.dayOfWeek) } ?: setOf(selectedDay))
    }
    var expShare by remember(initial?.id) {
        mutableIntStateOf((initial?.expReward ?: 25).coerceAtLeast(0))
    }
    var ladderEnabled by remember(initial?.id) { mutableStateOf(false) }
    var ladderStep by remember(initial?.id) { mutableIntStateOf(5) }
    var ladderLevels by remember(initial?.id) { mutableIntStateOf(3) }
    var error by remember(initial?.id) { mutableStateOf<String?>(null) }

    fun usedFor(dow: Int): Int = state.expUsedByDay[dow] ?: 0
    val maxShare: Int = if (editing && initial != null) {
        (pool - usedFor(initial.dayOfWeek) + initial.expReward).coerceAtLeast(0)
    } else {
        selectedDays.minOfOrNull { dow -> (pool - usedFor(dow)).coerceAtLeast(0) } ?: pool
    }
    // Keep the stepper inside the pool at all times.
    val safeExpShare = expShare.coerceIn(0, maxShare)

    val library = remember { SeedData.weeklyProgram.distinctBy { it.name } }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false),
        containerColor = c.surfaceElevated
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                if (editing) "EDIT EXERCISE" else "ADD EXERCISE",
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = AccendPalette.AccentWhite
            )

            if (!editing) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(true to "LIBRARY", false to "CUSTOM").forEach { (isLib, label) ->
                        val active = useLibrary == isLib
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) AccendPalette.AccentWhite else c.surfaceInner)
                                .border(1.dp, if (active) AccendPalette.AccentWhite else c.borderStrong, RoundedCornerShape(10.dp))
                                .clickable { useLibrary = isLib }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = if (active) AccendPalette.OnAccentWhite else c.textSecondary
                            )
                        }
                    }
                }

                if (useLibrary) {
                    Text(
                        "Pick a built-in exercise (with its progression ladder) or switch to Custom.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        library.forEach { spec ->
                            val active = librarySpec == spec
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) AccendPalette.AccentWhite else c.surfaceInner)
                                    .border(1.dp, if (active) AccendPalette.AccentWhite else c.borderStrong, RoundedCornerShape(8.dp))
                                    .clickable {
                                        librarySpec = spec
                                        name = spec.name
                                        muscleGroup = spec.muscleGroup
                                        unit = spec.unit.takeIf { it in listOf(TargetUnit.REPS, TargetUnit.SECONDS, TargetUnit.MINUTES) } ?: TargetUnit.REPS
                                        sets = spec.sets
                                        targetText = spec.targetReps.toString()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    spec.name,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = if (active) AccendPalette.OnAccentWhite else c.textSecondary
                                )
                            }
                        }
                    }
                    librarySpec?.let { spec ->
                        val lvlCount = SeedData.buildLevelsFor(spec).size
                        Text(
                            "${spec.muscleGroup.displayName} · ${Format.exerciseTarget(spec.sets, spec.targetReps, spec.unit)}" +
                                if (lvlCount > 1) " · $lvlCount-level ladder" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = c.textMuted
                        )
                    }
                }
            }

            // Name (custom/edit; in library mode it mirrors the picked spec)
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 30) name = it },
                label = { Text("Exercise name (max 30 chars)") },
                singleLine = true,
                enabled = !useLibrary || editing,
                modifier = Modifier.fillMaxWidth().testTag("plan_sheet_name")
            )

            if (!useLibrary || editing) {
                Text("MUSCLE GROUP", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MuscleGroup.entries.forEach { mg ->
                        val active = mg == muscleGroup
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) AccendPalette.AccentWhite else c.surfaceInner)
                                .border(1.dp, if (active) AccendPalette.AccentWhite else c.borderStrong, RoundedCornerShape(8.dp))
                                .clickable { muscleGroup = mg }
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text(
                                mg.shortLabel,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (active) AccendPalette.OnAccentWhite else c.textSecondary
                            )
                        }
                    }
                }

                Text("UNIT", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(TargetUnit.REPS, TargetUnit.SECONDS, TargetUnit.MINUTES).forEach { u ->
                        val active = u == unit
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (active) AccendPalette.AccentWhite else c.surfaceInner)
                                .border(1.dp, if (active) AccendPalette.AccentWhite else c.borderStrong, RoundedCornerShape(8.dp))
                                .clickable { unit = u }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                u.name,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = if (active) AccendPalette.OnAccentWhite else c.textSecondary
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("SETS", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
                    Spacer(Modifier.height(4.dp))
                    PlanStepper(
                        valueText = sets.toString(),
                        onMinus = { sets = (sets - 1).coerceIn(1, 10) },
                        onPlus = { sets = (sets + 1).coerceIn(1, 10) },
                        enabled = !useLibrary || editing
                    )
                }
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { v -> targetText = v.filter { it.isDigit() }.take(3) },
                    label = { Text("Target (1–999)") },
                    singleLine = true,
                    enabled = !useLibrary || editing,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f).testTag("plan_sheet_target")
                )
            }

            Text("TRAINING DAYS", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..7).forEach { dow ->
                    val active = dow in selectedDays
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) AccendPalette.AccentWhite else c.surfaceInner)
                            .border(1.dp, if (active) AccendPalette.AccentWhite else c.borderStrong, RoundedCornerShape(8.dp))
                            .clickable {
                                if (!editing) {
                                    selectedDays = if (dow in selectedDays) selectedDays - dow else selectedDays + dow
                                }
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            dayLabels[dow - 1],
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = if (active) AccendPalette.OnAccentWhite else c.textSecondary
                        )
                    }
                }
            }
            if (editing) {
                Text("Editing applies to this day's row only.", style = MaterialTheme.typography.bodySmall, color = c.textMuted)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("EXP SHARE", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
                    Text(
                        "Max $maxShare left in pool",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                }
                PlanStepper(
                    valueText = "+$safeExpShare EXP",
                    onMinus = { expShare = (safeExpShare - 5).coerceIn(0, maxShare) },
                    onPlus = { expShare = (safeExpShare + 5).coerceIn(0, maxShare) }
                )
            }

            if (!useLibrary || editing) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TacticalCheckbox(checked = ladderEnabled, onCheckedChange = { ladderEnabled = !ladderEnabled })
                    Spacer(Modifier.width(8.dp))
                    Text("Rep ladder (start, step, levels)", style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
                }
                if (ladderEnabled) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("STEP PER LEVEL", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
                            Spacer(Modifier.height(4.dp))
                            PlanStepper(
                                valueText = "+$ladderStep",
                                onMinus = { ladderStep = (ladderStep - 1).coerceIn(1, 99) },
                                onPlus = { ladderStep = (ladderStep + 1).coerceIn(1, 99) }
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("NUMBER OF LEVELS", style = MaterialTheme.typography.labelSmall, color = c.textMuted)
                            Spacer(Modifier.height(4.dp))
                            PlanStepper(
                                valueText = "$ladderLevels",
                                onMinus = { ladderLevels = (ladderLevels - 1).coerceIn(2, 10) },
                                onPlus = { ladderLevels = (ladderLevels + 1).coerceIn(2, 10) }
                            )
                        }
                    }
                    Text(
                        "Levels start at the target above and increase by the step.",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textMuted
                    )
                }
            }

            error?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodyMedium, color = c.danger)
            }

            PrimaryWhiteButton(
                text = if (editing) "SAVE CHANGES" else "ADD TO PLAN",
                testTag = "plan_sheet_save",
                onClick = {
                    val target = targetText.toIntOrNull()
                    when {
                        name.trim().isEmpty() -> error = "Give the exercise a name."
                        target == null || target !in 1..999 -> error = "Target must be between 1 and 999."
                        selectedDays.isEmpty() -> error = "Pick at least one training day."
                        !editing && useLibrary && librarySpec == null -> error = "Pick an exercise from the library or switch to Custom."
                        !editing && selectedDays.any { dow ->
                            (state.exercisesByDay[dow]?.size ?: 0) >= AppConfig.MAX_ACTIVE_EXERCISES_PER_DAY
                        } -> error = "A selected day already has ${AppConfig.MAX_ACTIVE_EXERCISES_PER_DAY} active exercises."
                        else -> {
                            val safeSets = sets.coerceIn(1, 10)
                            val buildCustomLevels = {
                                if (ladderEnabled) {
                                    (0 until ladderLevels).map { i ->
                                        ProgressionLevel(
                                            name = name.trim(),
                                            sets = safeSets,
                                            target = (target + i * ladderStep).coerceAtMost(999)
                                        )
                                    }
                                } else {
                                    listOf(ProgressionLevel(name.trim(), safeSets, target!!))
                                }
                            }
                            if (editing && initial != null) {
                                onUpdate(
                                    initial.id,
                                    name.trim(),
                                    safeSets,
                                    target!!,
                                    safeExpShare,
                                    if (ladderEnabled) buildCustomLevels() else null
                                )
                            } else if (useLibrary && librarySpec != null) {
                                val spec = librarySpec!!
                                onAdd(
                                    spec.name,
                                    spec.muscleGroup,
                                    spec.unit,
                                    spec.sets,
                                    spec.targetReps,
                                    selectedDays.sorted(),
                                    safeExpShare,
                                    false,
                                    SeedData.buildLevelsFor(spec)
                                )
                            } else {
                                onAdd(
                                    name.trim(),
                                    muscleGroup,
                                    unit,
                                    safeSets,
                                    target!!,
                                    selectedDays.sorted(),
                                    safeExpShare,
                                    true,
                                    buildCustomLevels()
                                )
                            }
                        }
                    }
                }
            )
        }
    }
}

@Composable
private fun PlanStepper(
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    enabled: Boolean = true
) {
    val c = AccendThemeTokens.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(c.surfaceInner)
            .border(1.dp, c.borderStrong, RoundedCornerShape(10.dp))
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onMinus, enabled = enabled, modifier = Modifier.size(36.dp)) {
            Text("−", style = MaterialTheme.typography.titleMedium, color = if (enabled) c.textPrimary else c.textMuted)
        }
        Text(valueText, style = MaterialTheme.typography.labelMedium, color = c.textPrimary, modifier = Modifier.padding(horizontal = 8.dp))
        IconButton(onClick = onPlus, enabled = enabled, modifier = Modifier.size(36.dp)) {
            Text("+", style = MaterialTheme.typography.titleMedium, color = if (enabled) c.textPrimary else c.textMuted)
        }
    }
}
