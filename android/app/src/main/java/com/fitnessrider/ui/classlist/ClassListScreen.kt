package com.fitnessrider.ui.classlist

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsBike
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fitnessrider.AppVariant
import com.fitnessrider.data.TrackDurationRepair
import com.fitnessrider.model.AppSettings
import com.fitnessrider.model.Rider3DClient
import com.fitnessrider.model.Rider3DScene
import com.fitnessrider.model.WorkoutClass
import com.fitnessrider.model.Rider3DStartAction
import com.fitnessrider.model.isRider3DActive
import com.fitnessrider.model.isRider3DHostStuck
import com.fitnessrider.model.rider3DStartAction
import com.fitnessrider.model.selectInitialRider3DSceneId
import com.fitnessrider.theme.*
import com.fitnessrider.ui.components.SegmentProgressBar
import com.fitnessrider.ui.components.TopNavBar
import com.fitnessrider.util.VersionLifecycleManager
import kotlinx.coroutines.launch

private var hasCheckedRider3DHostThisLaunch = false

private data class Rider3DStuckPrompt(val pendingClass: WorkoutClass?)

@Composable
fun ClassListScreen(
    classes: List<WorkoutClass>,
    onClassClick: (WorkoutClass, Boolean) -> Unit,
    onEditClick: (WorkoutClass) -> Unit,
    onNewClassClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onDuplicateClick: (WorkoutClass) -> Unit,
    onShareClick: (WorkoutClass) -> Unit,
    onDeleteClick: (WorkoutClass) -> Unit
) {
    val context = LocalContext.current
    val settings = remember { AppSettings.getInstance(context) }
    val coroutineScope = rememberCoroutineScope()
    var isWarningDismissed by rememberSaveable { mutableStateOf(false) }
    val remainingDays = remember { VersionLifecycleManager.getRemainingDays(context) }
    val repairProgress by TrackDurationRepair.progress.collectAsState()

    var pendingClassFor3D by remember { mutableStateOf<WorkoutClass?>(null) }
    var classNeedingRider3DHost by remember { mutableStateOf<WorkoutClass?>(null) }
    var rider3dScenes by remember { mutableStateOf<List<Rider3DScene>>(emptyList()) }
    var selectedSceneId by remember { mutableStateOf("1") }
    var isLoadingScenes by remember { mutableStateOf(false) }
    var isEnteringTraining by remember { mutableStateOf(false) }
    var rider3dErrorMessage by remember { mutableStateOf<String?>(null) }
    var rider3dFailedStep by remember { mutableStateOf<String?>(null) }

    var classPendingDelete by remember { mutableStateOf<WorkoutClass?>(null) }
    var stuckPrompt by remember { mutableStateOf<Rider3DStuckPrompt?>(null) }
    var isExitingStuckHost by remember { mutableStateOf(false) }
    var stuckExitFailed by remember { mutableStateOf(false) }

    suspend fun isRider3DHostStuckNow(): Boolean {
        val res = Rider3DClient.fetchStage(settings.rider3dHost, timeoutMs = 1500)
        val status = res.data?.status ?: return false
        return isRider3DHostStuck(status)
    }

    fun loadRider3DScenesForClass(workoutClass: WorkoutClass) {
        pendingClassFor3D = workoutClass
        isLoadingScenes = true
        isEnteringTraining = false
        rider3dErrorMessage = null
        rider3dFailedStep = null
        coroutineScope.launch {
            val res = Rider3DClient.fetchScenes(settings.rider3dHost)
            isLoadingScenes = false
            if (res.isSuccess && res.data != null) {
                rider3dScenes = res.data
                selectedSceneId = selectInitialRider3DSceneId(res.data, settings.rider3dLastSceneId)
            } else {
                rider3dScenes = emptyList()
                rider3dFailedStep = "scenes"
                rider3dErrorMessage = res.errorMessage ?: "無法取得 3D 場景清單"
            }
        }
    }

    fun startRider3DEnterTraining(workoutClass: WorkoutClass) {
        val sceneId = selectedSceneId.ifBlank { "1" }
        settings.rider3dLastSceneId = sceneId
        isEnteringTraining = true
        rider3dErrorMessage = null
        rider3dFailedStep = null
        val durationMs = if (workoutClass.totalDurationMs > 0) workoutClass.totalDurationMs else workoutClass.segments.sumOf { it.durationMs }
        coroutineScope.launch {
            val res = Rider3DClient.enterTraining(
                hostInput = settings.rider3dHost,
                classId = workoutClass.id,
                classTitle = workoutClass.title,
                classDurationMs = durationMs,
                sceneId = sceneId
            )
            isEnteringTraining = false
            if (res.isSuccess) {
                pendingClassFor3D = null
                onClassClick(workoutClass, true)
            } else {
                rider3dFailedStep = "enter"
                rider3dErrorMessage = res.errorMessage ?: "無法連線至 3D 主機啟動訓練"
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCheckedRider3DHostThisLaunch &&
            isRider3DActive(AppVariant.isRider3D, settings.isRider3DEnabled, settings.rider3dHost)
        ) {
            hasCheckedRider3DHostThisLaunch = true
            if (isRider3DHostStuckNow()) {
                stuckExitFailed = false
                stuckPrompt = Rider3DStuckPrompt(null)
            }
        }
    }

    LaunchedEffect(classes) {
        TrackDurationRepair.start(context, classes.flatMap { it.segments })
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CanvasWhite)
    ) {
        TopNavBar(
            title = "課表清單",
            leading = {
                IconButton(onClick = onSettingsClick) {
                    Icon(Icons.Default.Settings, contentDescription = "設定", tint = Color.White)
                }
            },
            trailing = {
                IconButton(onClick = onNewClassClick) {
                    Icon(Icons.Default.AddCircle, contentDescription = "新增課表", tint = Color.White)
                }
            }
        )

        if (!isWarningDismissed && !VersionLifecycleManager.isVipActive(context) && remainingDays in 1..7) {
            Surface(
                color = Color(0xFFFFF3CD),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .border(1.dp, Color(0xFFFFEEBA), RoundedCornerShape(8.dp))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = Color(0xFF856404),
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "試用即將到期提醒",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF856404)
                        )
                        Text(
                            text = "目前全功能免費試用將於 ${remainingDays} 天後到期。可前往設定輸入授權碼啟用專業版。",
                            fontSize = 12.sp,
                            color = Color(0xFF856404).copy(alpha = 0.85f)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(VersionLifecycleManager.updateUrl)).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                }
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                e.printStackTrace()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Text("更新", fontSize = 12.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(
                        onClick = { isWarningDismissed = true },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "關閉提示",
                            tint = Color(0xFF856404),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        Text(
            text = repairProgress?.let { (done, total) -> "正在讀取曲目長度 $done/$total" } ?: " ",
            fontSize = 12.sp,
            color = TextSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )

        if (classes.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.AutoMirrored.Filled.DirectionsBike,
                        contentDescription = null,
                        modifier = Modifier.size(64.dp),
                        tint = TopBarGreen
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "尚未建立任何飛輪課表",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "點擊右上角「+」開始編排課表",
                        fontSize = 14.sp,
                        color = TextSecondary
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                items(classes, key = { it.id }) { workoutClass ->
                    ClassCard(
                        workoutClass = workoutClass,
                        onPlayClick = {
                            when (rider3DStartAction(AppVariant.isRider3D, settings.isRider3DEnabled, settings.rider3dHost)) {
                                Rider3DStartAction.PickScene -> coroutineScope.launch {
                                    if (isRider3DHostStuckNow()) {
                                        stuckExitFailed = false
                                        stuckPrompt = Rider3DStuckPrompt(workoutClass)
                                    } else {
                                        loadRider3DScenesForClass(workoutClass)
                                    }
                                }
                                Rider3DStartAction.NeedsHost -> classNeedingRider3DHost = workoutClass
                                Rider3DStartAction.PlainStart -> onClassClick(workoutClass, false)
                            }
                        },
                        onEditClick = { onEditClick(workoutClass) },
                        onDuplicateClick = { onDuplicateClick(workoutClass) },
                        onShareClick = { onShareClick(workoutClass) },
                        onDeleteClick = { classPendingDelete = workoutClass }
                    )
                }
            }
        }

        classPendingDelete?.let { target ->
            AlertDialog(
                onDismissRequest = { classPendingDelete = null },
                title = { Text("確認刪除課表", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = TextPrimary) },
                text = {
                    Text(
                        "確定要刪除「${target.title}」嗎？此動作無法復原。",
                        fontSize = 14.sp,
                        color = TextSecondary
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        classPendingDelete = null
                        onDeleteClick(target)
                    }) { Text("刪除", color = AccentRed, fontWeight = FontWeight.Bold) }
                },
                dismissButton = {
                    TextButton(onClick = { classPendingDelete = null }) { Text("取消") }
                }
            )
        }

        stuckPrompt?.let { prompt ->
            AlertDialog(
                onDismissRequest = { if (!isExitingStuckHost) stuckPrompt = null },
                title = {
                    Text(
                        text = "3D 主機上一堂課還沒結束",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = TextPrimary
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "3D 主機仍在執行上一堂課的場景（可能是 App 中途關閉）。要結束它嗎？",
                            color = TextPrimary
                        )
                        if (stuckExitFailed) {
                            Text(
                                text = "無法結束 3D 主機上的課，請在電腦上關閉場景",
                                color = AccentRed
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !isExitingStuckHost,
                        onClick = {
                            isExitingStuckHost = true
                            stuckExitFailed = false
                            coroutineScope.launch {
                                val ended = Rider3DClient.endClassOnHost(settings.rider3dHost)
                                isExitingStuckHost = false
                                if (ended) {
                                    stuckPrompt = null
                                    prompt.pendingClass?.let { loadRider3DScenesForClass(it) }
                                } else {
                                    stuckExitFailed = true
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen)
                    ) {
                        Text("結束", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        enabled = !isExitingStuckHost,
                        onClick = { stuckPrompt = null }
                    ) {
                        Text("先不要", color = TextSecondary, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        classNeedingRider3DHost?.let { targetClass ->
            AlertDialog(
                onDismissRequest = { classNeedingRider3DHost = null },
                title = {
                    Text(
                        text = "尚未設定 3D 主機",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = TextPrimary
                    )
                },
                text = {
                    Text(
                        text = "已啟用 3D Biking 連動，但主機位址未設定或格式不正確。",
                        color = TextPrimary
                    )
                },
                confirmButton = {
                    Button(
                        onClick = {
                            classNeedingRider3DHost = null
                            onSettingsClick()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen)
                    ) {
                        Text("前往設定", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            classNeedingRider3DHost = null
                            onClassClick(targetClass, false)
                        }
                    ) {
                        Text("不連 3D 直接上課", color = TextSecondary, fontWeight = FontWeight.Bold)
                    }
                }
            )
        }

        pendingClassFor3D?.let { targetClass ->
            AlertDialog(
                onDismissRequest = {
                    if (!isLoadingScenes && !isEnteringTraining) {
                        pendingClassFor3D = null
                    }
                },
                title = {
                    Text(
                        text = if (rider3dErrorMessage != null) "3D 主機連線失敗" else "選擇 3D 騎乘場景",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = TextPrimary
                    )
                },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        when {
                            isLoadingScenes -> {
                                Text("正在從 3D 主機讀取場景清單...", fontSize = 14.sp, color = TextSecondary)
                            }
                            isEnteringTraining -> {
                                Text("正在通知 3D 主機啟動場景...", fontSize = 14.sp, color = TextSecondary)
                            }
                            rider3dErrorMessage != null -> {
                                Text(text = rider3dErrorMessage ?: "", fontSize = 14.sp, color = AccentRed)
                                Text(
                                    text = "您可以點擊「重試」，或選擇「不連 3D 直接上課」單獨播放課表。",
                                    fontSize = 13.sp,
                                    color = TextSecondary
                                )
                            }
                            rider3dScenes.isEmpty() -> {
                                Text(
                                    text = "主機未提供特定場景清單，將使用預設場景 (1) 啟動。",
                                    fontSize = 14.sp,
                                    color = TextSecondary
                                )
                            }
                            else -> {
                                rider3dScenes.forEach { scene ->
                                    val isSelected = scene.id == selectedSceneId
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .border(
                                                1.dp,
                                                if (isSelected) TopBarGreenDark else CardBorder,
                                                RoundedCornerShape(8.dp)
                                            )
                                            .background(if (isSelected) TopBarGreen.copy(alpha = 0.12f) else Color.White)
                                            .clickable { selectedSceneId = scene.id }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(
                                            selected = isSelected,
                                            onClick = { selectedSceneId = scene.id }
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = scene.name,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = TextPrimary
                                            )
                                            if (scene.description.isNotBlank()) {
                                                Text(
                                                    text = scene.description,
                                                    fontSize = 12.sp,
                                                    color = TextSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                val wc = targetClass
                                pendingClassFor3D = null
                                onClassClick(wc, false)
                            },
                            enabled = !isLoadingScenes && !isEnteringTraining
                        ) {
                            Text("不連 3D 直接上課", color = TextSecondary, fontWeight = FontWeight.Bold)
                        }
                        if (rider3dErrorMessage != null) {
                            Button(
                                onClick = {
                                    if (rider3dFailedStep == "enter") {
                                        startRider3DEnterTraining(targetClass)
                                    } else {
                                        loadRider3DScenesForClass(targetClass)
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen)
                            ) {
                                Text("重試", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Button(
                                onClick = { startRider3DEnterTraining(targetClass) },
                                enabled = !isLoadingScenes && !isEnteringTraining,
                                colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen)
                            ) {
                                Text("進入 3D 課堂", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { pendingClassFor3D = null },
                        enabled = !isLoadingScenes && !isEnteringTraining
                    ) {
                        Text("取消", color = TextSecondary)
                    }
                }
            )
        }
    }
}

@Composable
private fun ClassCard(
    workoutClass: WorkoutClass,
    onPlayClick: () -> Unit,
    onEditClick: () -> Unit,
    onDuplicateClick: () -> Unit,
    onShareClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .background(Color.White)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardHeaderBackground)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = workoutClass.title,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "⏱ ${workoutClass.formattedDuration} (${workoutClass.totalDurationMs / 1000} 秒)",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                    Text(
                        text = "🔥 ${workoutClass.estimatedCalories.toInt()} kcal",
                        fontSize = 13.sp,
                        color = TextSecondary
                    )
                }
            }

            IconButton(onClick = onDuplicateClick) {
                Icon(Icons.Default.ContentCopy, contentDescription = "複製課表", tint = TextSecondary)
            }
            IconButton(onClick = onShareClick) {
                Icon(Icons.Default.Share, contentDescription = "分享課表包", tint = TextSecondary)
            }
            IconButton(onClick = onDeleteClick) {
                Icon(Icons.Default.Delete, contentDescription = "刪除課表", tint = AccentRed)
            }
        }

        HorizontalDivider(color = CardBorder)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onPlayClick,
                colors = ButtonDefaults.buttonColors(containerColor = TopBarGreen),
                shape = RoundedCornerShape(24.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White)
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "上課開騎", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column(modifier = Modifier.weight(1f)) {
                SegmentProgressBar(segments = workoutClass.segments, height = 32.dp)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${workoutClass.segments.size} 首曲目・共 ${workoutClass.segments.sumOf { it.cues.size }} 個動作點",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            OutlinedButton(
                onClick = onEditClick,
                shape = RoundedCornerShape(6.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TopBarGreenDark),
                border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(brush = androidx.compose.ui.graphics.SolidColor(TopBarGreenDark)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = "編輯", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
