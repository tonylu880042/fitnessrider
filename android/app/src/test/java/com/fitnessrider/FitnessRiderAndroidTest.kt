package com.fitnessrider

import com.fitnessrider.audio.PLAYBACK_RATE_RANGE
import com.fitnessrider.audio.CrossfadeCalculator
import com.fitnessrider.audio.CrossfadeFinishCoordinator
import com.fitnessrider.audio.HapticFeedbackManager
import com.fitnessrider.audio.SynchronizedOnceCache
import com.fitnessrider.audio.QuickTrackInfo
import com.fitnessrider.audio.StreamingPreviousAction
import com.fitnessrider.audio.StreamingSessionCandidate
import com.fitnessrider.audio.estimatedPlaybackPositionMs
import com.fitnessrider.audio.isDecodeStalled
import com.fitnessrider.audio.isPlaybackStalled
import com.fitnessrider.audio.sanitizedStreamingDurationMs
import com.fitnessrider.audio.segmentIndexForNowPlaying
import com.fitnessrider.audio.selectStreamingSessionIndex
import com.fitnessrider.audio.shouldFollowTrackChange
import com.fitnessrider.audio.shouldResyncClock
import com.fitnessrider.audio.shouldResyncToPlayerPosition
import com.fitnessrider.audio.streamingPreviousAction
import com.fitnessrider.audio.quickTrackInfo
import com.fitnessrider.data.ExternalMusicEntry
import com.fitnessrider.data.MusicSource
import com.fitnessrider.data.RiderClassArchiveService
import com.fitnessrider.data.isAudioDocument
import com.fitnessrider.model.*
import com.fitnessrider.ui.editor.ImportedTrackInfo
import com.fitnessrider.ui.editor.buildSegmentsForImportedTracks
import com.fitnessrider.ui.editor.musicTitleFromFileName
import com.fitnessrider.ui.editor.resolveUniqueMusicFileName
import com.fitnessrider.ui.editor.reindexedSegments
import com.fitnessrider.ui.editor.segmentWithAnalyzedTrack
import com.fitnessrider.ui.editor.segmentsAfterMove
import com.fitnessrider.ui.editor.segmentsAfterRemoval
import com.fitnessrider.ui.editor.selectedIndexAfterMove
import com.fitnessrider.ui.editor.renamedSegmentTitle
import com.fitnessrider.ui.editor.selectedIndexAfterRemoval
import com.fitnessrider.ui.hud.hudRequestedOrientation
import com.fitnessrider.ui.hud.hudScale
import com.fitnessrider.ui.hud.playlistAutoScrollTarget
import com.fitnessrider.ui.hud.playlistSearchIndices
import com.fitnessrider.ui.hud.rateStepForSwipe
import com.fitnessrider.ui.hud.STREAMING_FOLLOW_DEBOUNCE_MS
import com.fitnessrider.ui.hud.StreamingFollowAction
import com.fitnessrider.ui.hud.StreamingFollowState
import com.fitnessrider.ui.hud.segmentStepForSwipe
import com.fitnessrider.ui.hud.shouldAutoStartOnHudEntry
import com.fitnessrider.ui.hud.soleNonBrowserPackage
import com.fitnessrider.ui.hud.streamingFollowStep
import com.fitnessrider.ui.musiclibrary.IMPORT_PROGRESS_DELAY_MS
import com.fitnessrider.ui.musiclibrary.MusicLibraryTrack
import com.fitnessrider.ui.musiclibrary.importProgressFraction
import com.fitnessrider.ui.musiclibrary.buildMusicLibraryTracks
import com.fitnessrider.ui.musiclibrary.buildSegmentsFromExternalSelection
import com.fitnessrider.ui.musiclibrary.buildSegmentsFromLibrarySelection
import com.fitnessrider.ui.musiclibrary.buildStreamingSegment
import com.fitnessrider.ui.musiclibrary.streamingDurationMsFromInput
import com.fitnessrider.ui.musiclibrary.copyMusicFileOrCleanup
import com.fitnessrider.ui.musiclibrary.filterExternalMusicEntries
import com.fitnessrider.ui.musiclibrary.filterMusicLibraryTracks
import com.fitnessrider.auth.LicenseVerificationService
import com.fitnessrider.util.VersionLifecycleManager
import com.fitnessrider.util.VipSerialVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.math.roundToInt

class FitnessRiderAndroidTest {

    @Test
    fun testPostureTypesAndDefaultRPM() {
        assertEquals(85, PostureType.SEATED_FLAT.defaultRpm)
        assertEquals(60, PostureType.STANDING_CLIMB.defaultRpm)
        assertEquals(110, PostureType.SPRINT.defaultRpm)
        assertEquals("抽車節奏跳躍", PostureType.JUMPS.localizedName)
        assertEquals(PostureType.STANDING_CLIMB, PostureType.fromRaw("STANDING_CLIMB"))
    }

    @Test
    fun testHandPositionAndPostureDefaults() {
        assertEquals(HandPosition.POSITION_1, PostureType.SEATED_FLAT.defaultHandPosition)
        assertEquals(HandPosition.POSITION_2, PostureType.STANDING_FLAT.defaultHandPosition)
        assertEquals(HandPosition.POSITION_3, PostureType.STANDING_CLIMB.defaultHandPosition)
        assertEquals(HandPosition.POSITION_3, PostureType.SPRINT.defaultHandPosition)
        assertEquals(HandPosition.POSITION_2, PostureType.JUMPS.defaultHandPosition)

        assertEquals("1 號位", HandPosition.POSITION_1.shortTitle)
        assertEquals("2 號位", HandPosition.POSITION_2.shortTitle)
        assertEquals("3 號位", HandPosition.POSITION_3.shortTitle)

        assertEquals(HandPosition.POSITION_1, HandPosition.fromValue(1))
        assertEquals(HandPosition.POSITION_2, HandPosition.fromValue(2))
        assertEquals(HandPosition.POSITION_3, HandPosition.fromValue(3))
        assertEquals(HandPosition.POSITION_1, HandPosition.fromValue(99))
    }

    @Test
    fun testCoachingReminderLibrary() {
        assertEquals(20, CoachingReminderLibrary.generalMotion.size)
        assertEquals(9, CoachingReminderLibrary.generalBody.size)

        val climbCues = CoachingReminderLibrary.specificReminders(PostureType.STANDING_CLIMB)
        assertTrue(climbCues.isNotEmpty())
        assertTrue(climbCues.contains("站立的姿勢來爬坡，鍛練股四頭肌的力量"))

        val categories = CoachingReminderLibrary.categories(PostureType.STANDING_CLIMB)
        assertEquals(3, categories.size)
        assertEquals("站姿重爬坡 專屬指令", categories[0].title)
    }

    @Test
    fun testWorkoutDurationFormatting() {
        val workout = WorkoutClass(
            title = "測試課表",
            totalDurationMs = 2700000
        )
        assertEquals("45:00", workout.formattedDuration)

        val segment = WorkoutSegment(
            title = "測試段落",
            durationMs = 185000
        )
        assertEquals("03:05", segment.formattedDuration)
    }

    @Test
    fun testWithRecalculatedTotalsMatchesSegmentsAndIosFormula() {
        val workoutClass = WorkoutClass(
            title = "測試課表",
            totalDurationMs = 999,
            estimatedCalories = 999.0,
            segments = listOf(
                WorkoutSegment(title = "暖身", durationMs = 118_000, intensityZone = 1),
                WorkoutSegment(title = "提速", durationMs = 93_000, intensityZone = 3),
                WorkoutSegment(title = "全力衝刺", durationMs = 206_000, intensityZone = 5)
            )
        )

        val recalculated = workoutClass.withRecalculatedTotals()

        assertEquals(417_000, recalculated.totalDurationMs)
        assertEquals(85.8, recalculated.estimatedCalories, 0.001)

        val empty = workoutClass.copy(segments = emptyList()).withRecalculatedTotals()
        assertEquals(0, empty.totalDurationMs)
        assertEquals(0.0, empty.estimatedCalories, 0.001)

        val unknownZone = WorkoutClass(
            segments = listOf(WorkoutSegment(durationMs = 60_000, intensityZone = 0))
        ).withRecalculatedTotals()
        assertEquals(60_000, unknownZone.totalDurationMs)
        assertEquals(10.0, unknownZone.estimatedCalories, 0.001)
    }

    @Test
    fun testTempoClampingAndPercentageStepping() {
        var currentRate = 1.0

        currentRate += 0.02
        assertEquals(1.02, (currentRate * 100).roundToInt() / 100.0, 0.001)

        currentRate -= 0.04
        assertEquals(0.98, (currentRate * 100).roundToInt() / 100.0, 0.001)

        var clampedRate = 1.50.coerceIn(PLAYBACK_RATE_RANGE)
        assertEquals(1.20, clampedRate, 0.001)

        clampedRate = 0.50.coerceIn(PLAYBACK_RATE_RANGE)
        assertEquals(0.80, clampedRate, 0.001)
    }

    @Test
    fun testRiderClassJsonSerializationRoundTrip() {
        val testClass = WorkoutClass(
            id = "test-class-1",
            title = "高燃脂耐力騎行",
            author = "Tony",
            totalDurationMs = 300000,
            estimatedCalories = 150.0,
            segments = listOf(
                WorkoutSegment(
                    id = "seg-1",
                    classId = "test-class-1",
                    orderIndex = 0,
                    title = "熱身爬坡段",
                    musicFileName = "track1.mp3",
                    durationMs = 300000,
                    baseBpm = 128.0,
                    playbackRate = 1.04,
                    intensityZone = 3,
                    cues = listOf(
                        WorkoutCue(
                            id = "cue-1",
                            segmentId = "seg-1",
                            offsetMs = 0,
                            posture = PostureType.SEATED_FLAT,
                            handPosition = HandPosition.POSITION_1,
                            targetRpm = 85,
                            resistanceLevel = "LEVEL 4",
                            message = "坐姿熱身",
                            reminders = listOf("椅墊坐滿", "身體放輕鬆")
                        ),
                        WorkoutCue(
                            id = "cue-2",
                            segmentId = "seg-1",
                            offsetMs = 60000,
                            posture = PostureType.STANDING_CLIMB,
                            handPosition = HandPosition.POSITION_3,
                            targetRpm = 65,
                            resistanceLevel = "LEVEL 7",
                            message = "重齒爬坡抽車",
                            reminders = listOf("站立的姿勢來爬坡，鍛練股四頭肌的力量", "不要甩肩膀")
                        )
                    )
                )
            )
        )

        val json = RiderClassArchiveService.serializeClassToJson(testClass)
        assertTrue(json.contains("\"handPosition\": 3"))
        assertTrue(json.contains("站立的姿勢來爬坡，鍛練股四頭肌的力量"))

        val decoded = RiderClassArchiveService.deserializeJsonToClass(json)
        assertEquals("test-class-1", decoded.id)
        assertEquals("高燃脂耐力騎行", decoded.title)
        assertEquals(1, decoded.segments.size)

        val cues = decoded.segments[0].cues
        assertEquals(2, cues.size)

        assertEquals(PostureType.SEATED_FLAT, cues[0].posture)
        assertEquals(HandPosition.POSITION_1, cues[0].handPosition)
        assertEquals(listOf("椅墊坐滿", "身體放輕鬆"), cues[0].reminders)

        assertEquals(PostureType.STANDING_CLIMB, cues[1].posture)
        assertEquals(HandPosition.POSITION_3, cues[1].handPosition)
        assertEquals(listOf("站立的姿勢來爬坡，鍛練股四頭肌的力量", "不要甩肩膀"), cues[1].reminders)
    }

    @Test
    fun testRiderClassZipEntryIsStoredWithRealSizesForIosCompat() {
        val payload = "{\"title\":\"測試課表\"}".toByteArray(Charsets.UTF_8)
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(output).use { zos ->
            RiderClassArchiveService.writeStoredEntry(zos, "workout_class.json", payload)
        }
        val zip = output.toByteArray()

        assertEquals(0x50, zip[0].toInt() and 0xFF)
        assertEquals(0x4b, zip[1].toInt() and 0xFF)
        assertEquals(0x03, zip[2].toInt() and 0xFF)
        assertEquals(0x04, zip[3].toInt() and 0xFF)

        val generalPurposeFlag = (zip[6].toInt() and 0xFF) or ((zip[7].toInt() and 0xFF) shl 8)
        assertEquals("data descriptor bit (bit 3) must not be set", 0, generalPurposeFlag and 0x08)

        val method = (zip[8].toInt() and 0xFF) or ((zip[9].toInt() and 0xFF) shl 8)
        assertEquals("method must be STORED (0)", 0, method)

        val compressedSize = ((zip[18].toInt() and 0xFF)) or
            ((zip[19].toInt() and 0xFF) shl 8) or
            ((zip[20].toInt() and 0xFF) shl 16) or
            ((zip[21].toInt() and 0xFF) shl 24)
        val uncompressedSize = ((zip[22].toInt() and 0xFF)) or
            ((zip[23].toInt() and 0xFF) shl 8) or
            ((zip[24].toInt() and 0xFF) shl 16) or
            ((zip[25].toInt() and 0xFF) shl 24)

        assertEquals(payload.size, compressedSize)
        assertEquals(payload.size, uncompressedSize)
        assertTrue(compressedSize != 0)
    }

    @Test
    fun testRegenerateIdsProducesFreshIdsOnEveryImport() {
        val original = WorkoutClass(
            id = "original-class",
            title = "分享課表",
            segments = listOf(
                WorkoutSegment(
                    id = "original-seg",
                    classId = "original-class",
                    musicFileName = "track.mp3",
                    cues = listOf(
                        WorkoutCue(id = "original-cue", segmentId = "original-seg")
                    )
                )
            )
        )

        val firstImport = RiderClassArchiveService.regenerateIds(original)
        val secondImport = RiderClassArchiveService.regenerateIds(original)

        assertNotEquals("original-class", firstImport.id)
        assertNotEquals("original-class", secondImport.id)
        assertNotEquals(firstImport.id, secondImport.id)

        assertEquals(firstImport.id, firstImport.segments[0].classId)
        assertEquals(firstImport.segments[0].id, firstImport.segments[0].cues[0].segmentId)
        assertEquals(secondImport.id, secondImport.segments[0].classId)
        assertEquals(secondImport.segments[0].id, secondImport.segments[0].cues[0].segmentId)
        assertNotEquals(firstImport.segments[0].id, secondImport.segments[0].id)
        assertNotEquals(firstImport.segments[0].cues[0].id, secondImport.segments[0].cues[0].id)
    }

    @Test
    fun testResolveImportedFileNamesReusesIdenticalAndSuffixesDifferentContent() {
        val musicDir = java.nio.file.Files.createTempDirectory("musicDir").toFile()
        try {
            val existingSameContent = File(musicDir, "track.mp3")
            existingSameContent.writeBytes(byteArrayOf(1, 2, 3))

            val existingDifferentContent = File(musicDir, "collide.mp3")
            existingDifferentContent.writeBytes(byteArrayOf(9, 9, 9))

            val incomingSameContentTemp = File.createTempFile("incoming", ".tmp")
            incomingSameContentTemp.writeBytes(byteArrayOf(1, 2, 3))

            val incomingDifferentContentTemp = File.createTempFile("incoming", ".tmp")
            incomingDifferentContentTemp.writeBytes(byteArrayOf(4, 5, 6))

            val incomingNewTemp = File.createTempFile("incoming", ".tmp")
            incomingNewTemp.writeBytes(byteArrayOf(7, 8))

            val extracted = mapOf(
                "track.mp3" to incomingSameContentTemp,
                "collide.mp3" to incomingDifferentContentTemp,
                "brand_new.mp3" to incomingNewTemp
            )

            val mapping = RiderClassArchiveService.resolveImportedFileNames(extracted, musicDir)

            assertEquals("track.mp3", mapping["track.mp3"])
            assertEquals(byteArrayOf(1, 2, 3).toList(), existingSameContent.readBytes().toList())

            val renamed = mapping["collide.mp3"]!!
            assertNotEquals("collide.mp3", renamed)
            assertEquals(byteArrayOf(9, 9, 9).toList(), existingDifferentContent.readBytes().toList())
            assertEquals(byteArrayOf(4, 5, 6).toList(), File(musicDir, renamed).readBytes().toList())

            assertEquals("brand_new.mp3", mapping["brand_new.mp3"])
            assertEquals(byteArrayOf(7, 8).toList(), File(musicDir, "brand_new.mp3").readBytes().toList())
        } finally {
            musicDir.deleteRecursively()
        }
    }

    @Test
    fun testM4RealtimeCalorieAccumulationAndBounds() {
        val totalClassSec = 3000
        val totalCalories = 500.0

        var elapsedSec = 0
        var ratio = (elapsedSec.toDouble() / totalClassSec).coerceIn(0.0, 1.0)
        assertEquals(0, (totalCalories * ratio).toInt())

        elapsedSec = 1500
        ratio = (elapsedSec.toDouble() / totalClassSec).coerceIn(0.0, 1.0)
        assertEquals(250, (totalCalories * ratio).toInt())

        elapsedSec = 3000
        ratio = (elapsedSec.toDouble() / totalClassSec).coerceIn(0.0, 1.0)
        assertEquals(500, (totalCalories * ratio).toInt())

        elapsedSec = 3200
        ratio = (elapsedSec.toDouble() / totalClassSec).coerceIn(0.0, 1.0)
        assertEquals(500, (totalCalories * ratio).toInt())
    }

    @Test
    fun testM4IntensityZoneColorMapping() {
        val z1 = com.fitnessrider.theme.colorForZone(1)
        val z2 = com.fitnessrider.theme.colorForZone(2)
        val z3 = com.fitnessrider.theme.colorForZone(3)
        val z4 = com.fitnessrider.theme.colorForZone(4)
        val z5 = com.fitnessrider.theme.colorForZone(5)

        assertEquals(com.fitnessrider.theme.Zone1, z1)
        assertEquals(com.fitnessrider.theme.Zone2, z2)
        assertEquals(com.fitnessrider.theme.Zone3, z3)
        assertEquals(com.fitnessrider.theme.Zone4, z4)
        assertEquals(com.fitnessrider.theme.Zone5, z5)
    }

    @Test
    fun testM4AudioSeekingBounds() {
        val duration = 180.0

        var currentOffset = 5.0
        var targetOffset = (currentOffset - 10.0).coerceIn(0.0, duration)
        assertEquals(0.0, targetOffset, 0.001)

        currentOffset = 30.0
        targetOffset = (currentOffset + 10.0).coerceIn(0.0, duration)
        assertEquals(40.0, targetOffset, 0.001)

        currentOffset = 175.0
        targetOffset = (currentOffset + 10.0).coerceIn(0.0, duration)
        assertEquals(180.0, targetOffset, 0.001)
    }

    @Test
    fun testVersionLifecycleExpiration() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val buildTime = manager.buildTimeMs
        val oneDayMs = 86_400_000L

        val day0 = buildTime
        org.junit.Assert.assertFalse(manager.isExpired(overrideCurrentTimeMs = day0))
        assertEquals(7, manager.getRemainingDays(overrideCurrentTimeMs = day0))

        val day3 = buildTime + (3 * oneDayMs)
        org.junit.Assert.assertFalse(manager.isExpired(overrideCurrentTimeMs = day3))
        assertEquals(4, manager.getRemainingDays(overrideCurrentTimeMs = day3))

        val day6 = buildTime + (6 * oneDayMs)
        org.junit.Assert.assertFalse(manager.isExpired(overrideCurrentTimeMs = day6))
        assertEquals(1, manager.getRemainingDays(overrideCurrentTimeMs = day6))

        val day7 = buildTime + (7 * oneDayMs)
        org.junit.Assert.assertTrue(manager.isExpired(overrideCurrentTimeMs = day7))
        assertEquals(0, manager.getRemainingDays(overrideCurrentTimeMs = day7))

        val day10 = buildTime + (10 * oneDayMs)
        org.junit.Assert.assertTrue(manager.isExpired(overrideCurrentTimeMs = day10))
        assertEquals(0, manager.getRemainingDays(overrideCurrentTimeMs = day10))

        org.junit.Assert.assertTrue(manager.getFormattedBuildDate().isNotEmpty())
        org.junit.Assert.assertTrue(manager.getFormattedExpirationDate().isNotEmpty())
        org.junit.Assert.assertTrue(manager.updateUrl.startsWith("https://"))

        val fakePrefs = FakeSharedPreferences()
        fakePrefs.edit().putLong(manager.KEY_FIRST_LAUNCH_TIME, buildTime).apply()
        val fakeContext = MockContext(fakePrefs)

        org.junit.Assert.assertFalse(manager.isExpired(fakeContext, overrideCurrentTimeMs = day3))
        org.junit.Assert.assertFalse(fakePrefs.getBoolean(manager.KEY_IS_EXPIRED, false))
        assertEquals(day3, fakePrefs.getLong(manager.KEY_LAST_LAUNCH_TIME, 0L))
        assertEquals(4, manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = day3))

        val day5 = buildTime + (5 * oneDayMs)
        val remainingDay5 = manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = day5)
        assertEquals(2, remainingDay5)
        org.junit.Assert.assertTrue(remainingDay5 in 1..7)

        org.junit.Assert.assertTrue(manager.isExpired(fakeContext, overrideCurrentTimeMs = day10))
        org.junit.Assert.assertTrue(fakePrefs.getBoolean(manager.KEY_IS_EXPIRED, false))
        assertEquals(0, manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = day10))

        val day2 = buildTime + (2 * oneDayMs)
        org.junit.Assert.assertTrue("Rollback attempt after expiration must remain expired", manager.isExpired(fakeContext, overrideCurrentTimeMs = day2))
        assertEquals(0, manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = day2))
    }

    @Test
    fun testSevenDayTrialCalculationFromFirstLaunch() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val oneDayMs = 86_400_000L
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        val firstLaunchTime = 1775000000_000L

        org.junit.Assert.assertFalse(manager.isExpired(fakeContext, overrideCurrentTimeMs = firstLaunchTime))
        assertEquals(7, manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = firstLaunchTime))

        val day3 = firstLaunchTime + (3 * oneDayMs)
        org.junit.Assert.assertFalse(manager.isExpired(fakeContext, overrideCurrentTimeMs = day3))
        assertEquals(4, manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = day3))

        val day7 = firstLaunchTime + (7 * oneDayMs)
        org.junit.Assert.assertTrue(manager.isExpired(fakeContext, overrideCurrentTimeMs = day7))
        assertEquals(0, manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = day7))

        org.junit.Assert.assertTrue(manager.getFormattedTrialStartDate(fakeContext).isNotEmpty())
    }

    @Test
    fun testPromoCodeActivationAndAntiAbuse() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val oneDayMs = 86_400_000L
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        val firstLaunchTime = 1775000000_000L
        fakePrefs.edit().putLong(manager.KEY_FIRST_LAUNCH_TIME, firstLaunchTime).apply()

        val day10 = firstLaunchTime + (10 * oneDayMs)
        org.junit.Assert.assertTrue(manager.isExpired(fakeContext, overrideCurrentTimeMs = day10))

        val promoRes = manager.activateLicenseCode(fakeContext, "26FR-NR", overrideCurrentTimeMs = day10)
        org.junit.Assert.assertTrue(promoRes.first)
        org.junit.Assert.assertTrue(promoRes.second.contains("30 天"))
        org.junit.Assert.assertTrue(manager.isVipActive(fakeContext, overrideCurrentTimeMs = day10))
        org.junit.Assert.assertFalse(manager.isExpired(fakeContext, overrideCurrentTimeMs = day10))

        val duplicateRes = manager.activateLicenseCode(fakeContext, "26FR-NR", overrideCurrentTimeMs = day10)
        org.junit.Assert.assertFalse(duplicateRes.first)
        org.junit.Assert.assertTrue(duplicateRes.second.contains("無法重複領取") || duplicateRes.second.contains("已兌換過"))
    }

    private fun generateTestEcKeyPair() = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()

    private fun buildVipPayload(serialIdHex: String, planDays: Int): ByteArray {
        val serialIdBytes = ByteArray(4) { i ->
            serialIdHex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val buf = java.nio.ByteBuffer.allocate(7)
        buf.put(1)
        buf.put(serialIdBytes)
        buf.putShort(planDays.toShort())
        return buf.array()
    }

    private fun signVipSerial(privateKey: java.security.PrivateKey, serialIdHex: String, planDays: Int): String {
        val payload = buildVipPayload(serialIdHex, planDays)
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(privateKey)
        signer.update(payload)
        val sig = signer.sign()
        val payloadHex = payload.joinToString("") { "%02X".format(it) }
        val sigHex = sig.joinToString("") { "%02X".format(it) }
        return "FRVIP-$payloadHex-$sigHex"
    }

    @Test
    fun testVipLicenseActivationUnlocksExpiredState() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val oneDayMs = 86_400_000L
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        val firstLaunchTime = 1775000000_000L
        fakePrefs.edit().putLong(manager.KEY_FIRST_LAUNCH_TIME, firstLaunchTime).apply()
        val day35 = firstLaunchTime + (35 * oneDayMs)

        org.junit.Assert.assertTrue(manager.isExpired(fakeContext, overrideCurrentTimeMs = day35))
        assertEquals(0, manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = day35))

        val invalidRes = manager.activateLicenseCode(fakeContext, "INVALID-CODE-1234")
        org.junit.Assert.assertFalse(invalidRes.first)
        org.junit.Assert.assertTrue(manager.isExpired(fakeContext, overrideCurrentTimeMs = day35))

        org.junit.Assert.assertFalse(manager.activateLicenseCode(fakeContext, "RIDER-VIP-2026-PASS").first)
        org.junit.Assert.assertFalse(manager.activateLicenseCode(fakeContext, "RIDER-VIP-0000").first)
        org.junit.Assert.assertFalse(manager.activateLicenseCode(fakeContext, "FITNESS-PRO-ANNUAL-KEY").first)
        org.junit.Assert.assertTrue(manager.isExpired(fakeContext, overrideCurrentTimeMs = day35))

        val testKeyPair = generateTestEcKeyPair()
        val testPublicKeyB64 = Base64.getEncoder().encodeToString(testKeyPair.public.encoded)
        val validSerial = signVipSerial(testKeyPair.private, "AABBCCDD", 365)

        org.junit.Assert.assertNull(VipSerialVerifier.verify(validSerial))
        org.junit.Assert.assertFalse(manager.activateLicenseCode(fakeContext, validSerial).first)

        val validRes = manager.activateLicenseCode(fakeContext, validSerial, testVipPublicKeyOverride = testPublicKeyB64)
        org.junit.Assert.assertTrue(validRes.first)
        org.junit.Assert.assertTrue(manager.isVipActive(fakeContext, overrideCurrentTimeMs = day35))
        org.junit.Assert.assertFalse(manager.isExpired(fakeContext, overrideCurrentTimeMs = day35))
        assertEquals(365, manager.getRemainingDays(fakeContext, overrideCurrentTimeMs = day35))
    }

    @Test
    fun testVipSerialVerifierRejectsTamperedAndWrongKeySerials() {
        val keyPairA = generateTestEcKeyPair()
        val keyPairB = generateTestEcKeyPair()
        val publicKeyA = Base64.getEncoder().encodeToString(keyPairA.public.encoded)

        val serial = signVipSerial(keyPairA.private, "01020304", 30)

        val info = VipSerialVerifier.verify(serial, publicKeyA)
        assertEquals("01020304", info?.serialId)
        assertEquals(30, info?.planDays)

        val serialSignedByB = signVipSerial(keyPairB.private, "01020304", 30)
        org.junit.Assert.assertNull(VipSerialVerifier.verify(serialSignedByB, publicKeyA))

        val tamperedPayloadHex = "0101020304012C"
        val originalSigHex = serial.substringAfterLast('-')
        val tampered = "FRVIP-$tamperedPayloadHex-$originalSigHex"
        org.junit.Assert.assertNull(VipSerialVerifier.verify(tampered, publicKeyA))

        org.junit.Assert.assertNull(VipSerialVerifier.verify("RIDER-VIP-2026-PASS", publicKeyA))
        org.junit.Assert.assertNull(VipSerialVerifier.verify("RIDER-VIP-0000000000", publicKeyA))
    }

    @Test
    fun testPromoCodeOnlyAcceptsCurrentYear() {
        val currentYear = (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) % 100
        val currentYearCode = String.format("%02dFR-NR", currentYear)
        val pastYearCode = String.format("%02dFR-NR", (currentYear - 1 + 100) % 100)
        val futureYearCode = String.format("%02dFR-NR", (currentYear + 1) % 100)
        val farFutureYearCode = "99FR-NR"

        org.junit.Assert.assertTrue(VersionLifecycleManager.isPromoCode(currentYearCode))
        org.junit.Assert.assertFalse(VersionLifecycleManager.isPromoCode(pastYearCode))
        org.junit.Assert.assertFalse(VersionLifecycleManager.isPromoCode(futureYearCode))
        org.junit.Assert.assertFalse(VersionLifecycleManager.isPromoCode(farFutureYearCode))
    }

    @Test
    fun testMissingOrZeroVipExpiryIsNotTreatedAsVip() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        fakePrefs.edit().putBoolean(manager.KEY_VIP_ACTIVE, true).apply()

        org.junit.Assert.assertFalse(manager.isVipActive(fakeContext))
        org.junit.Assert.assertFalse(manager.isVipActive(fakeContext, overrideCurrentTimeMs = Long.MAX_VALUE - 1))
    }

    @Test
    fun testMustUpdateNeverLocksWhenBackendUnreachableOrDisabled() {
        org.junit.Assert.assertFalse(LicenseVerificationService.computeMustUpdate(0, currentVersionCode = 1))
        org.junit.Assert.assertFalse(LicenseVerificationService.computeMustUpdate(-1, currentVersionCode = 1))
        org.junit.Assert.assertFalse(LicenseVerificationService.computeMustUpdate(5, currentVersionCode = 5))
        org.junit.Assert.assertFalse(LicenseVerificationService.computeMustUpdate(5, currentVersionCode = 6))
        org.junit.Assert.assertTrue(LicenseVerificationService.computeMustUpdate(5, currentVersionCode = 4))
    }

    @Test
    fun testBusinessConstantsMatchAcrossPlatforms() {
        val candidates = listOf(
            java.io.File("../../promo.properties"),
            java.io.File("../promo.properties"),
            java.io.File("promo.properties")
        )
        val file = candidates.firstOrNull { it.exists() }
        org.junit.Assert.assertNotNull("promo.properties must exist", file)

        val props = java.util.Properties()
        file!!.inputStream().use { props.load(it) }

        val baseTrialDays = props.getProperty("BASE_TRIAL_DAYS", "7").trim().toInt()
        val promoTrialDays = props.getProperty("TRIAL_DAYS", "30").trim().toInt()

        org.junit.Assert.assertEquals(7, baseTrialDays)
        org.junit.Assert.assertEquals(30, promoTrialDays)
        org.junit.Assert.assertEquals(baseTrialDays, BuildConfig.LIFECYCLE_DAYS)
        org.junit.Assert.assertEquals(promoTrialDays, BuildConfig.PROMO_TOTAL_TRIAL_DAYS)
    }

    @Test
    fun testPromoCodeRedemptionFailsIfDeviceOlderThan30DaysAndDoesNotBurn() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        val now = System.currentTimeMillis()
        val firstLaunch35DaysAgo = now - 35 * 86_400_000L
        fakePrefs.edit()
            .putLong(manager.KEY_FIRST_LAUNCH_TIME, firstLaunch35DaysAgo)
            .apply()

        val currentYear = (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) % 100
        val promoCode = String.format("%02dFR-NR", currentYear)

        val (success, message) = manager.activateLicenseCode(fakeContext, promoCode)
        org.junit.Assert.assertFalse("Device older than 30 days must not succeed in redeeming promo", success)
        org.junit.Assert.assertTrue("Error message should explain 30-day limit exceeded", message.contains("超過 30 天"))

        val redeemedSet = fakePrefs.getStringSet(manager.KEY_REDEEMED_PROMOS, null)
        org.junit.Assert.assertFalse("Promo code must NOT be burned into redeemed set", redeemedSet?.contains(promoCode) == true)
        org.junit.Assert.assertFalse("VIP must NOT be active", manager.isVipActive(fakeContext))
    }

    @Test
    fun testVipActivationRespectsOverrideCurrentTimeMs() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        val keyPair = generateTestEcKeyPair()
        val publicKeyBase64 = java.util.Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val serial = signVipSerial(keyPair.private, "01020304", 365)

        val mockNow = 1750000000_000L
        val (success, _) = manager.activateLicenseCode(
            context = fakeContext,
            rawCode = serial,
            testVipPublicKeyOverride = publicKeyBase64,
            overrideCurrentTimeMs = mockNow
        )

        org.junit.Assert.assertTrue("VIP activation should succeed", success)
        val expectedExpiresMs = mockNow + (365L * 86_400_000L)
        val actualExpiresMs = fakePrefs.getLong(manager.KEY_VIP_EXPIRES, 0L)
        org.junit.Assert.assertEquals("VIP expiresMs must be calculated from overrideCurrentTimeMs", expectedExpiresMs, actualExpiresMs)
    }

    @Test
    fun testStackedVipExpiryPureFunction() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val oneDayMs = 86_400_000L
        val now = 1_800_000_000_000L

        assertEquals(now + 90 * oneDayMs, manager.stackedVipExpiry(now, null, 90))
        assertEquals(now + 30 * oneDayMs + 90 * oneDayMs, manager.stackedVipExpiry(now, now + 30 * oneDayMs, 90))
        assertEquals(now + 90 * oneDayMs, manager.stackedVipExpiry(now, now - 10 * oneDayMs, 90))
    }

    @Test
    fun testIsLifetimeVipPureFunction() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val oneDayMs = 86_400_000L
        val now = 1_800_000_000_000L

        org.junit.Assert.assertFalse(manager.isLifetimeVip(now + 9 * 365 * oneDayMs, now))
        org.junit.Assert.assertTrue(manager.isLifetimeVip(now + 11 * 365 * oneDayMs, now))
    }

    @Test
    fun testFreshLifetimeVipSerialDisplaysLifetimePlanNameAndMessage() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        val keyPair = generateTestEcKeyPair()
        val publicKeyBase64 = Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val serial = signVipSerial(keyPair.private, "9A9B9C9D", 36500)

        val mockNow = 1_800_000_000_000L
        val res = manager.activateLicenseCode(fakeContext, serial, testVipPublicKeyOverride = publicKeyBase64, overrideCurrentTimeMs = mockNow)
        org.junit.Assert.assertTrue(res.first)
        org.junit.Assert.assertTrue(res.second.contains("終身版 (VIP)"))
        org.junit.Assert.assertEquals("終身版 (VIP)", manager.getVipPlanName(fakeContext, overrideCurrentTimeMs = mockNow))
    }

    @Test
    fun testVipSerialStackingAddsPlanDaysToExistingExpiry() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)
        val oneDayMs = 86_400_000L

        val keyPair = generateTestEcKeyPair()
        val publicKeyBase64 = java.util.Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val serialA = signVipSerial(keyPair.private, "11112222", 100)
        val serialB = signVipSerial(keyPair.private, "33334444", 30)

        val mockNow = 1_800_000_000_000L
        val resA = manager.activateLicenseCode(fakeContext, serialA, testVipPublicKeyOverride = publicKeyBase64, overrideCurrentTimeMs = mockNow)
        org.junit.Assert.assertTrue(resA.first)
        val expiresAfterA = fakePrefs.getLong(manager.KEY_VIP_EXPIRES, 0L)
        assertEquals(mockNow + 100 * oneDayMs, expiresAfterA)

        val resB = manager.activateLicenseCode(fakeContext, serialB, testVipPublicKeyOverride = publicKeyBase64, overrideCurrentTimeMs = mockNow)
        org.junit.Assert.assertTrue(resB.first)
        val expiresAfterB = fakePrefs.getLong(manager.KEY_VIP_EXPIRES, 0L)
        assertEquals(expiresAfterA + 30 * oneDayMs, expiresAfterB)
    }

    @Test
    fun testSameVipSerialRedeemedTwiceDoesNotAddDays() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)
        val oneDayMs = 86_400_000L

        val keyPair = generateTestEcKeyPair()
        val publicKeyBase64 = java.util.Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val serial = signVipSerial(keyPair.private, "55556666", 200)

        val mockNow = 1_800_000_000_000L
        val first = manager.activateLicenseCode(fakeContext, serial, testVipPublicKeyOverride = publicKeyBase64, overrideCurrentTimeMs = mockNow)
        org.junit.Assert.assertTrue(first.first)
        val expiresAfterFirst = fakePrefs.getLong(manager.KEY_VIP_EXPIRES, 0L)
        assertEquals(mockNow + 200 * oneDayMs, expiresAfterFirst)

        val later = mockNow + 5 * oneDayMs
        val second = manager.activateLicenseCode(fakeContext, serial, testVipPublicKeyOverride = publicKeyBase64, overrideCurrentTimeMs = later)
        org.junit.Assert.assertTrue(second.first)
        org.junit.Assert.assertTrue(second.second.contains("已在本設備使用過"))
        val expiresAfterSecond = fakePrefs.getLong(manager.KEY_VIP_EXPIRES, 0L)
        assertEquals(expiresAfterFirst, expiresAfterSecond)
    }

    @Test
    fun testSameVipSerialReenteredAfterExpiryFails() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)
        val oneDayMs = 86_400_000L

        val keyPair = generateTestEcKeyPair()
        val publicKeyBase64 = java.util.Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val serial = signVipSerial(keyPair.private, "77778888", 10)

        val mockNow = 1_800_000_000_000L
        val first = manager.activateLicenseCode(fakeContext, serial, testVipPublicKeyOverride = publicKeyBase64, overrideCurrentTimeMs = mockNow)
        org.junit.Assert.assertTrue(first.first)

        val afterExpiry = mockNow + 20 * oneDayMs
        val second = manager.activateLicenseCode(fakeContext, serial, testVipPublicKeyOverride = publicKeyBase64, overrideCurrentTimeMs = afterExpiry)
        org.junit.Assert.assertFalse(second.first)
        org.junit.Assert.assertTrue(second.second.contains("已到期"))
    }

    @Test
    fun testPromoCodeCannotDowngradeActivePaidVip() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        val keyPair = generateTestEcKeyPair()
        val publicKeyBase64 = java.util.Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val serial = signVipSerial(keyPair.private, "0A0B0C0D", 365)

        val mockNow = 1_800_000_000_000L
        manager.getFirstLaunchTimeMs(fakeContext, overrideCurrentTimeMs = mockNow)
        org.junit.Assert.assertTrue(
            manager.activateLicenseCode(
                context = fakeContext,
                rawCode = serial,
                testVipPublicKeyOverride = publicKeyBase64,
                overrideCurrentTimeMs = mockNow
            ).first
        )
        val paidExpiresMs = fakePrefs.getLong(manager.KEY_VIP_EXPIRES, 0L)
        org.junit.Assert.assertEquals(mockNow + 365L * 86_400_000L, paidExpiresMs)

        val currentYear = (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) % 100
        val promoCode = String.format("%02dFR-NR", currentYear)
        val (promoOk, promoMsg) = manager.activateLicenseCode(
            context = fakeContext,
            rawCode = promoCode,
            overrideCurrentTimeMs = mockNow
        )
        org.junit.Assert.assertFalse("Promo code must not override an active paid VIP", promoOk)
        org.junit.Assert.assertTrue(promoMsg.contains("已有生效中的專業年繳版"))

        org.junit.Assert.assertEquals(paidExpiresMs, fakePrefs.getLong(manager.KEY_VIP_EXPIRES, 0L))
        org.junit.Assert.assertEquals("專業年繳版 (VIP)", manager.getVipPlanName(fakeContext))
        org.junit.Assert.assertFalse(
            fakePrefs.getStringSet(manager.KEY_REDEEMED_PROMOS, null)?.contains(promoCode) == true
        )
    }

    @Test
    fun testPromoBlockedByPaidVipMessageOnlyBlocksPaidVip() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val prefs = FakeSharedPreferences()
        val ctx = MockContext(prefs)
        val now = 1_800_000_000_000L
        val currentYear = (java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) % 100
        val promoCode = String.format("%02dFR-NR", currentYear)

        org.junit.Assert.assertNull(manager.promoBlockedByPaidVipMessage(ctx, promoCode, now))

        prefs.edit()
            .putBoolean(manager.KEY_VIP_ACTIVE, true)
            .putLong(manager.KEY_VIP_EXPIRES, now + 86_400_000L)
            .putString(manager.KEY_VIP_CODE, "25FR-NR")
            .apply()
        org.junit.Assert.assertNull(manager.promoBlockedByPaidVipMessage(ctx, promoCode, now))
        prefs.edit().putString(manager.KEY_VIP_CODE, "promo_verified").apply()
        org.junit.Assert.assertNull(manager.promoBlockedByPaidVipMessage(ctx, promoCode, now))

        prefs.edit().putString(manager.KEY_VIP_CODE, "FRVIP-01020304FFFF-AABB").apply()
        org.junit.Assert.assertTrue(
            manager.promoBlockedByPaidVipMessage(ctx, promoCode, now)?.contains("已有生效中的專業年繳版") == true
        )

        org.junit.Assert.assertNull(manager.promoBlockedByPaidVipMessage(ctx, "FRVIP-01020304FFFF-AABB", now))

        prefs.edit().putLong(manager.KEY_VIP_EXPIRES, now - 1L).apply()
        org.junit.Assert.assertNull(manager.promoBlockedByPaidVipMessage(ctx, promoCode, now))
    }

    @Test
    fun testIsPromoVipCodeIsYearAgnostic() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        org.junit.Assert.assertTrue(manager.isPromoVipCode("26FR-NR"))
        org.junit.Assert.assertTrue(manager.isPromoVipCode("99FR-NR"))
        org.junit.Assert.assertTrue(manager.isPromoVipCode("promo_verified"))
        org.junit.Assert.assertFalse(manager.isPromoVipCode("server_verified"))
        org.junit.Assert.assertFalse(manager.isPromoVipCode("FRVIP-01020304FFFF-AABB"))
        org.junit.Assert.assertFalse(manager.isPromoVipCode(null))
    }

    @Test
    fun testActivateVipFromServerWithPromoLabelsCorrectly() {
        val manager = com.fitnessrider.util.VersionLifecycleManager
        val fakePrefs = FakeSharedPreferences()
        val fakeContext = MockContext(fakePrefs)

        val expiresIso = java.time.Instant.now().plusSeconds(30 * 86400L).toString()
        manager.activateVipFromServer(fakeContext, expiresIso, isPromo = true, code = "26FR-NR")
        manager.recordPromoRedemption(fakeContext, "26FR-NR")

        org.junit.Assert.assertTrue(manager.isVipActive(fakeContext))
        org.junit.Assert.assertEquals(
            "推廣課程專屬版 (${com.fitnessrider.BuildConfig.PROMO_TOTAL_TRIAL_DAYS}天免費)",
            manager.getVipPlanName(fakeContext)
        )
        val redeemed = fakePrefs.getStringSet(manager.KEY_REDEEMED_PROMOS, null)
        org.junit.Assert.assertTrue(redeemed?.contains("26FR-NR") == true)
    }

    @Test
    fun testResolveUniqueMusicFileNameAppendsSuffixOnCollision() {
        assertEquals("track.mp3", resolveUniqueMusicFileName("track.mp3", emptySet()))

        assertEquals(
            "track_1.mp3",
            resolveUniqueMusicFileName("track.mp3", setOf("track.mp3"))
        )

        assertEquals(
            "track_2.mp3",
            resolveUniqueMusicFileName("track.mp3", setOf("track.mp3", "track_1.mp3"))
        )

        assertEquals("track_1", resolveUniqueMusicFileName("track", setOf("track")))
    }

    @Test
    fun testMusicTitleFromFileNameStripsExtension() {
        assertEquals("我的歌曲", musicTitleFromFileName("我的歌曲.mp3"))
        assertEquals("no_extension", musicTitleFromFileName("no_extension"))
    }

    @Test
    fun testBuildSegmentsForImportedTracksMapsEachUriToOneSegment() {
        val tracks = listOf(
            ImportedTrackInfo(fileName = "track_1.mp3", durationMs = 0, bpm = 0.0),
            ImportedTrackInfo(fileName = "曲目二.mp3", durationMs = 245_000, bpm = 132.5),
            ImportedTrackInfo(fileName = "track_1_1.mp3", durationMs = 180_000, bpm = 0.0)
        )

        val segments = buildSegmentsForImportedTracks(
            tracks = tracks,
            classId = "class-1",
            startOrderIndex = 2
        )

        assertEquals(3, segments.size)

        assertEquals(2, segments[0].orderIndex)
        assertEquals(3, segments[1].orderIndex)
        assertEquals(4, segments[2].orderIndex)
        segments.forEach { assertEquals("class-1", it.classId) }

        assertEquals("track_1", segments[0].title)
        assertEquals("曲目二", segments[1].title)
        assertEquals(245_000, segments[1].durationMs)

        assertEquals(300_000, segments[0].durationMs)
        assertEquals(128.0, segments[0].baseBpm, 0.001)
        assertEquals(132.5, segments[1].baseBpm, 0.001)
        assertEquals(180_000, segments[2].durationMs)
        assertEquals(128.0, segments[2].baseBpm, 0.001)

        segments.forEach { assertTrue(it.cues.isNotEmpty()) }
    }

    @Test
    fun testBuildMusicLibraryTracksReadsCacheAndSortsByTitle() {
        val cache = mapOf(
            "b_track.mp3" to (210_000 to 118.0),
            "a_track.mp3" to (190_000 to 126.0)
        )
        val tracks = buildMusicLibraryTracks(
            fileNames = listOf("b_track.mp3", "c_no_cache.mp3", "a_track.mp3")
        ) { cache[it] }

        assertEquals(listOf("a_track", "b_track", "c_no_cache"), tracks.map { it.title })

        val aTrack = tracks.first { it.fileName == "a_track.mp3" }
        assertEquals(190_000, aTrack.durationMs)
        assertEquals(126.0, aTrack.bpm, 0.001)

        val noCacheTrack = tracks.first { it.fileName == "c_no_cache.mp3" }
        assertEquals(300_000, noCacheTrack.durationMs)
        assertEquals(128.0, noCacheTrack.bpm, 0.001)
    }

    @Test
    fun testFilterMusicLibraryTracksMatchesTitleCaseInsensitive() {
        val tracks = listOf(
            MusicLibraryTrack("Sprint Fire.mp3", "Sprint Fire", 240_000, 140.0),
            MusicLibraryTrack("warmup_groove.mp3", "warmup_groove", 300_000, 120.0),
            MusicLibraryTrack("climb_anthem.mp3", "climb_anthem", 420_000, 130.0)
        )

        assertEquals(3, filterMusicLibraryTracks(tracks, "").size)
        assertEquals(1, filterMusicLibraryTracks(tracks, "sprint").size)
        assertEquals("Sprint Fire", filterMusicLibraryTracks(tracks, "SPRINT").first().title)
        assertEquals(0, filterMusicLibraryTracks(tracks, "不存在的曲名").size)
    }

    @Test
    fun testBuildSegmentsFromLibrarySelectionReusesExistingFilesWithoutCopying() {
        val selected = listOf(
            MusicLibraryTrack("climb_anthem.mp3", "climb_anthem", 420_000, 130.0),
            MusicLibraryTrack("sprint_fire.mp3", "sprint_fire", 240_000, 140.0)
        )

        val segments = buildSegmentsFromLibrarySelection(
            tracks = selected,
            classId = "class-42",
            startOrderIndex = 3
        )

        assertEquals(2, segments.size)
        assertEquals(3, segments[0].orderIndex)
        assertEquals(4, segments[1].orderIndex)
        assertEquals("climb_anthem.mp3", segments[0].musicFileName)
        assertEquals("sprint_fire.mp3", segments[1].musicFileName)
        assertEquals("climb_anthem", segments[0].title)
        assertEquals(420_000, segments[0].durationMs)
        assertEquals(130.0, segments[0].baseBpm, 0.001)
        assertEquals(240_000, segments[1].durationMs)
        assertEquals(140.0, segments[1].baseBpm, 0.001)
    }

    @Test
    fun testMusicSourceIsExternalUriDetectsContentScheme() {
        assertTrue(MusicSource.isExternalUri("content://com.android.externalstorage.documents/tree/1234/document/5678"))
        assertFalse(MusicSource.isExternalUri("track.mp3"))
        assertFalse(MusicSource.isExternalUri(""))
    }

    @Test
    fun testIsAudioDocumentMatchesByMimeOrExtension() {
        assertTrue(isAudioDocument("track.mp3", "audio/mpeg"))
        assertTrue(isAudioDocument("track.MP3", null))
        assertTrue(isAudioDocument("track.m4a", null))
        assertFalse(isAudioDocument("cover.jpg", "image/jpeg"))
        assertFalse(isAudioDocument("readme.txt", null))
    }

    @Test
    fun testBuildSegmentsFromExternalSelectionUsesContentUriAsMusicFileName() {
        val entries = listOf(
            ExternalMusicEntry("content://docs/tree/1/document/warmup.mp3", "warmup.mp3"),
            ExternalMusicEntry("content://docs/tree/1/document/sprint.mp3", "sprint.mp3")
        )

        val segments = buildSegmentsFromExternalSelection(
            entries = entries,
            analyzed = mapOf(
                "content://docs/tree/1/document/warmup.mp3" to (212_000 to 118.5),
                "content://docs/tree/1/document/sprint.mp3" to (187_500 to 140.0)
            ),
            classId = "class-external",
            startOrderIndex = 2
        )

        assertEquals(2, segments.size)
        assertEquals(2, segments[0].orderIndex)
        assertEquals(3, segments[1].orderIndex)
        assertEquals("content://docs/tree/1/document/warmup.mp3", segments[0].musicFileName)
        assertEquals("content://docs/tree/1/document/sprint.mp3", segments[1].musicFileName)
        assertEquals("warmup", segments[0].title)
        assertEquals("sprint", segments[1].title)
        assertEquals(212_000, segments[0].durationMs)
        assertEquals(118.5, segments[0].baseBpm, 0.001)
        assertEquals(187_500, segments[1].durationMs)
        assertEquals(140.0, segments[1].baseBpm, 0.001)
        assertTrue(MusicSource.isExternalUri(segments[0].musicFileName))
    }

    @Test
    fun testBuildSegmentsFromExternalSelectionFallsBackWhenNotAnalyzed() {
        val segments = buildSegmentsFromExternalSelection(
            entries = listOf(ExternalMusicEntry("content://docs/1", "a.mp3")),
            analyzed = emptyMap(),
            classId = "c",
            startOrderIndex = 0
        )
        assertEquals(300_000, segments[0].durationMs)
        assertEquals(128.0, segments[0].baseBpm, 0.001)
    }

    @Test
    fun testSegmentWithAnalyzedTrackWriteBackRules() {
        val base = WorkoutSegment(
            id = "s", classId = "c", orderIndex = 0, title = "t", musicFileName = "t.mp3",
            durationMs = 300_000, baseBpm = 128.0, cues = emptyList()
        )
        val updated = segmentWithAnalyzedTrack(base, 201_000, 120.0)
        assertEquals(201_000, updated.durationMs)
        assertEquals(120.0, updated.baseBpm, 0.001)

        val calibrated = base.copy(baseBpm = 100.0)
        val keptBpm = segmentWithAnalyzedTrack(calibrated, 201_000, 120.0)
        assertEquals(201_000, keptBpm.durationMs)
        assertEquals(100.0, keptBpm.baseBpm, 0.001)

        val real = base.copy(durationMs = 201_000, baseBpm = 120.0)
        assertEquals(real, segmentWithAnalyzedTrack(real, 201_000, 120.0))

        val fallback = base.copy(durationMs = 201_000, baseBpm = 128.0)
        assertEquals(fallback, segmentWithAnalyzedTrack(fallback, 300_000, 128.0))
    }

    @Test
    fun testSegmentsNeedingDurationRepairPicksOnlyPlaceholderDurationWithMusic() {
        val needs = WorkoutSegment(id = "a", musicFileName = "a.mp3", durationMs = 300_000)
        val fixed = WorkoutSegment(id = "b", musicFileName = "b.mp3", durationMs = 201_000)
        val noMusic = WorkoutSegment(id = "c", musicFileName = "", durationMs = 300_000)
        val blankMusic = WorkoutSegment(id = "d", musicFileName = "  ", durationMs = 300_000)
        assertEquals(listOf(needs), segmentsNeedingDurationRepair(listOf(needs, fixed, noMusic, blankMusic)))
    }

    @Test
    fun testIsStreamingSegment() {
        assertTrue(isStreamingSegment(WorkoutSegment(musicFileName = "")))
        assertTrue(isStreamingSegment(WorkoutSegment(musicFileName = "   ")))
        assertFalse(isStreamingSegment(WorkoutSegment(musicFileName = "missing.mp3")))
    }

    @Test
    fun testNormalizedStreamingPlaylistUrl() {
        val spotify = "https://open.spotify.com/playlist/37i9dQZF1DX?si=abc"
        assertEquals(spotify, normalizedStreamingPlaylistUrl(spotify))
        assertEquals(spotify, normalizedStreamingPlaylistUrl("  $spotify \n"))
        assertEquals("https://www.kkbox.com/tw/zh/playlist/abc", normalizedStreamingPlaylistUrl("https://www.kkbox.com/tw/zh/playlist/abc"))
        assertEquals("", normalizedStreamingPlaylistUrl(""))
        assertEquals("", normalizedStreamingPlaylistUrl("   "))
        assertNull(normalizedStreamingPlaylistUrl("http://open.spotify.com/playlist/abc"))
        assertNull(normalizedStreamingPlaylistUrl("intent://scan/#Intent;scheme=zxing;end"))
        assertNull(normalizedStreamingPlaylistUrl("spotify:playlist:37i9dQZF1DX"))
        assertNull(normalizedStreamingPlaylistUrl("file:///sdcard/list.m3u"))
        assertNull(normalizedStreamingPlaylistUrl("javascript:alert(1)"))
        assertNull(normalizedStreamingPlaylistUrl("https://"))
        assertNull(normalizedStreamingPlaylistUrl("https:///playlist"))
        assertNull(normalizedStreamingPlaylistUrl("open.spotify.com/playlist/abc"))
        assertNull(normalizedStreamingPlaylistUrl("https://open.spotify.com/play list"))
    }

    @Test
    fun testRiderClassArchiveStreamingPlaylistUrl() {
        val url = "https://open.spotify.com/playlist/37i9dQZF1DX"
        val json = RiderClassArchiveService.serializeClassToJson(WorkoutClass(id = "c1", streamingPlaylistUrl = url))
        assertEquals(url, RiderClassArchiveService.deserializeJsonToClass(json).streamingPlaylistUrl)

        val legacyJson = """{"id":"c1","title":"舊課表","author":"A","createdAt":"","totalDurationMs":0,"estimatedCalories":0,"segments":[]}"""
        assertEquals("", RiderClassArchiveService.deserializeJsonToClass(legacyJson).streamingPlaylistUrl)

        for (bad in listOf("http://open.spotify.com/x", "intent://x#Intent;end", "spotify:playlist:abc", "file:///x", "not a url")) {
            val badJson = RiderClassArchiveService.serializeClassToJson(WorkoutClass(id = "c1", streamingPlaylistUrl = bad))
            assertEquals("", RiderClassArchiveService.deserializeJsonToClass(badJson).streamingPlaylistUrl)
        }

        val nullJson = """{"id":"c1","streamingPlaylistUrl":null,"segments":[]}"""
        assertEquals("", RiderClassArchiveService.deserializeJsonToClass(nullJson).streamingPlaylistUrl)
    }

    @Test
    fun testRegenerateIdsKeepsStreamingPlaylistUrl() {
        val url = "https://open.spotify.com/playlist/abc"
        val regenerated = RiderClassArchiveService.regenerateIds(WorkoutClass(id = "c1", streamingPlaylistUrl = url))
        assertEquals(url, regenerated.streamingPlaylistUrl)
    }

    @Test
    fun testStreamingDurationMs() {
        assertEquals(215_000, streamingDurationMs(3, 35))
        assertEquals(1_000, streamingDurationMs(0, 1))
        assertEquals(3_600_000, streamingDurationMs(60, 0))
        assertNull(streamingDurationMs(3, 60))
        assertNull(streamingDurationMs(0, 0))
        assertNull(streamingDurationMs(60, 1))
        assertNull(streamingDurationMs(61, 0))
        assertNull(streamingDurationMs(-1, 30))
        assertNull(streamingDurationMs(3, -1))
    }

    @Test
    fun testStreamingDurationMsFromInput() {
        assertEquals(215_000, streamingDurationMsFromInput("3", "35"))
        assertEquals(45_000, streamingDurationMsFromInput("", "45"))
        assertEquals(180_000, streamingDurationMsFromInput("3", ""))
        assertNull(streamingDurationMsFromInput("", ""))
        assertNull(streamingDurationMsFromInput("3", "75"))
        assertNull(streamingDurationMsFromInput("x", "10"))
    }

    @Test
    fun testBuildStreamingSegmentHasNoMusicFileAndKeepsEnteredValues() {
        val segment = buildStreamingSegment("Blinding Lights", 200_000, "class-1", 4)
        assertTrue(isStreamingSegment(segment))
        assertEquals("Blinding Lights", segment.title)
        assertEquals(200_000, segment.durationMs)
        assertEquals(128.0, segment.baseBpm, 0.0001)
        assertEquals(1.0, segment.playbackRate, 0.0001)
        assertEquals("class-1", segment.classId)
        assertEquals(4, segment.orderIndex)
    }

    @Test
    fun testSegmentWithAnalyzedTrackLeavesStreamingSegmentUntouched() {
        val streaming = WorkoutSegment(musicFileName = "", durationMs = 215_000, baseBpm = 128.0)
        assertEquals(streaming, segmentWithAnalyzedTrack(streaming, 180_000, 120.0))
    }

    @Test
    fun testCrossfadeDurationIsZeroWhenStreamingSegmentInvolved() {
        assertEquals(
            0.0,
            CrossfadeCalculator.effectiveDuration(
                requestedDuration = 3.0,
                segmentDuration = 60.0,
                isAutoPauseEnabled = false,
                involvesStreaming = true
            ),
            0.0001
        )
        assertEquals(
            3.0,
            CrossfadeCalculator.effectiveDuration(
                requestedDuration = 3.0,
                segmentDuration = 60.0,
                isAutoPauseEnabled = false,
                involvesStreaming = false
            ),
            0.0001
        )
        assertEquals(
            0.0,
            CrossfadeCalculator.manualJumpFadeDuration(
                requestedDuration = 3.0,
                targetSegmentDuration = 60.0,
                isAutoPauseEnabled = false,
                isPlaying = true,
                involvesStreaming = true
            ),
            0.0001
        )
    }

    @Test
    fun testShouldCorrectDurationRequiresMoreThanOneSecondDifference() {
        assertEquals(true, shouldCorrectDuration(300_000, 201_000))
        assertEquals(false, shouldCorrectDuration(201_500, 201_000))
        assertEquals(false, shouldCorrectDuration(201_000, 202_000))
        assertEquals(true, shouldCorrectDuration(201_000, 202_001))
        assertEquals(false, shouldCorrectDuration(300_000, 0))
        assertEquals(false, shouldCorrectDuration(300_000, -1))
    }

    @Test
    fun testFilterExternalMusicEntriesMatchesDisplayNameCaseInsensitive() {
        val entries = listOf(
            ExternalMusicEntry("content://docs/1", "Sprint Fire.mp3"),
            ExternalMusicEntry("content://docs/2", "warmup_groove.mp3")
        )

        assertEquals(2, filterExternalMusicEntries(entries, "").size)
        assertEquals(1, filterExternalMusicEntries(entries, "sprint").size)
        assertEquals("Sprint Fire.mp3", filterExternalMusicEntries(entries, "SPRINT").first().displayName)
        assertEquals(0, filterExternalMusicEntries(entries, "不存在").size)
    }

    @Test
    fun testCopyMusicFileOrCleanupDeletesPartialFileOnMidStreamFailure() {
        val tempDir = kotlin.io.path.createTempDirectory(prefix = "music_import_test").toFile()
        try {
            val destFile = java.io.File(tempDir, "track.mp3")

            val flakyInput = object : InputStream() {
                var bytesServed = 0
                override fun read(): Int {
                    if (bytesServed >= 4) throw IOException("模擬讀取中斷")
                    bytesServed++
                    return 0x42
                }
            }

            val copied = copyMusicFileOrCleanup(destFile) { flakyInput }

            assertFalse("複製中途失敗要回報 false", copied)
            assertFalse("失敗後半成品檔案必須被刪除，不能留下截斷檔佔用檔名", destFile.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testCopyMusicFileOrCleanupSucceedsAndWritesFullContent() {
        val tempDir = kotlin.io.path.createTempDirectory(prefix = "music_import_test").toFile()
        try {
            val destFile = java.io.File(tempDir, "track.mp3")
            val sourceBytes = byteArrayOf(1, 2, 3, 4, 5)

            val copied = copyMusicFileOrCleanup(destFile) { sourceBytes.inputStream() }

            assertTrue(copied)
            assertTrue(destFile.exists())
            assertTrue(sourceBytes.contentEquals(destFile.readBytes()))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun testZipSlipPathTraversalBlocked() {
        val baseDir = kotlin.io.path.createTempDirectory("music_base").toFile()
        try {
            val maliciousNames = listOf(
                "../evil.mp3",
                "../../etc/passwd",
                "sub/../../evil.mp3"
            )
            for (name in maliciousNames) {
                val target = java.io.File(baseDir, name)
                val isSafe = target.canonicalPath.startsWith(baseDir.canonicalPath + java.io.File.separator)
                assertFalse("Path traversal name '$name' should be rejected", isSafe)
            }
            val validName = "valid_track.mp3"
            val validTarget = java.io.File(baseDir, validName)
            val isValidSafe = validTarget.canonicalPath.startsWith(baseDir.canonicalPath + java.io.File.separator)
            assertTrue("Normal track name should be accepted", isValidSafe)
        } finally {
            baseDir.deleteRecursively()
        }
    }

    @Test
    fun testEqualPowerCrossfadeCalculation() {
        val (out0, in0) = CrossfadeCalculator.calculateEqualPowerVolumes(0.0)
        assertEquals(1.0f, out0, 0.0001f)
        assertEquals(0.0f, in0, 0.0001f)

        val (out1, in1) = CrossfadeCalculator.calculateEqualPowerVolumes(1.0)
        assertEquals(0.0f, out1, 0.0001f)
        assertEquals(1.0f, in1, 0.0001f)

        val (outMid, inMid) = CrossfadeCalculator.calculateEqualPowerVolumes(0.5)
        assertEquals(0.7071f, outMid, 0.001f)
        assertEquals(0.7071f, inMid, 0.001f)

        val testPoints = listOf(0.0, 0.1, 0.25, 0.33, 0.5, 0.67, 0.75, 0.9, 1.0)
        for (p in testPoints) {
            val (vOut, vIn) = CrossfadeCalculator.calculateEqualPowerVolumes(p)
            val totalPower = (vOut * vOut) + (vIn * vIn)
            assertEquals("Power should be 1.0 at progress $p", 1.0f, totalPower, 0.001f)
        }

        val (outNeg, inNeg) = CrossfadeCalculator.calculateEqualPowerVolumes(-0.5)
        assertEquals(1.0f, outNeg, 0.0001f)
        assertEquals(0.0f, inNeg, 0.0001f)

        val (outOver, inOver) = CrossfadeCalculator.calculateEqualPowerVolumes(1.8)
        assertEquals(0.0f, outOver, 0.0001f)
        assertEquals(1.0f, inOver, 0.0001f)
    }

    @Test
    fun testEffectiveCrossfadeDuration() {
        val autoPauseDuration = CrossfadeCalculator.effectiveDuration(
            requestedDuration = 2.0,
            segmentDuration = 60.0,
            isAutoPauseEnabled = true
        )
        assertEquals(0.0, autoPauseDuration, 0.0001)

        val zeroDuration = CrossfadeCalculator.effectiveDuration(
            requestedDuration = 0.0,
            segmentDuration = 60.0,
            isAutoPauseEnabled = false
        )
        assertEquals(0.0, zeroDuration, 0.0001)

        val normalDuration = CrossfadeCalculator.effectiveDuration(
            requestedDuration = 2.0,
            segmentDuration = 60.0,
            isAutoPauseEnabled = false
        )
        assertEquals(2.0, normalDuration, 0.0001)

        val shortDuration = CrossfadeCalculator.effectiveDuration(
            requestedDuration = 2.0,
            segmentDuration = 1.0,
            isAutoPauseEnabled = false
        )
        assertEquals(0.5, shortDuration, 0.0001)
    }

    @Test
    fun testAppSettingsCrossfadeDuration() {
        val fakePrefs = FakeSharedPreferences()
        val mockContext = MockContext(fakePrefs)
        val settings = AppSettings(mockContext)

        assertEquals(2.0, settings.crossfadeDurationSeconds, 0.0001)

        settings.crossfadeDurationSeconds = 3.0
        assertEquals(3.0, settings.crossfadeDurationSeconds, 0.0001)

        settings.crossfadeDurationSeconds = 0.0
        assertEquals(0.0, settings.crossfadeDurationSeconds, 0.0001)
    }

    @Test
    fun testCrossfadeOptionsSecondsMatchAcrossPlatforms() {
        val options = AppSettings.CROSSFADE_OPTIONS_SECONDS
        assertEquals(listOf(0.0, 1.0, 2.0, 3.0, 5.0, 8.0, 10.0, 15.0), options)
        org.junit.Assert.assertTrue("預設值 2 秒必須仍是合法選項之一", options.contains(2.0))
    }

    @Test
    fun testImportProgressFraction() {
        assertEquals(0f, importProgressFraction(0, 0), 0.0001f)
        assertEquals(0f, importProgressFraction(3, -1), 0.0001f)
        assertEquals(0f, importProgressFraction(0, 5), 0.0001f)
        assertEquals(0.4f, importProgressFraction(2, 5), 0.0001f)
        assertEquals(1f, importProgressFraction(5, 5), 0.0001f)
        assertEquals(1f, importProgressFraction(7, 5), 0.0001f)
        assertEquals(0f, importProgressFraction(-2, 5), 0.0001f)
    }

    @Test
    fun testImportProgressDelayMatchesAcrossPlatforms() {
        assertEquals(500L, IMPORT_PROGRESS_DELAY_MS)
    }

    @Test
    fun testAntiAbuseCodesMatchAcrossPlatforms() {
        val codes = com.fitnessrider.auth.LicenseVerificationService.antiAbuseCodes
        assertEquals(
            setOf(
                "PROMO_EXPIRED",
                "PROMO_ALREADY_REDEEMED",
                "VIP_SERIAL_ALREADY_CLAIMED",
                "VIP_ALREADY_ACTIVE",
                "PROMO_YEAR_EXPIRED",
                "VIP_SERIAL_ALREADY_USED"
            ),
            codes
        )
        org.junit.Assert.assertTrue(codes.contains("VIP_SERIAL_ALREADY_USED"))
    }

    @Test
    fun testAppSettingsHapticFeedbackEnabled() {
        val fakePrefs = FakeSharedPreferences()
        val mockContext = MockContext(fakePrefs)
        val settings = AppSettings(mockContext)
        val originalValue = settings.isHapticFeedbackEnabled

        assertTrue(settings.isHapticFeedbackEnabled)

        settings.isHapticFeedbackEnabled = false
        assertFalse(settings.isHapticFeedbackEnabled)

        settings.isHapticFeedbackEnabled = originalValue
    }

    @Test
    fun testCrossfadeFinishRejectsReentrantStaleTrackEndedForOldPlayer() {
        val coordinator = CrossfadeFinishCoordinator(startSegmentIndex = 4)
        coordinator.startCrossfade()
        assertTrue(coordinator.isCrossfading)

        var reentrantGuardPassed = false
        val finished = coordinator.finishCrossfade {
            if (coordinator.shouldHandleTrackEnded(endedPlayerIndex = 0)) {
                reentrantGuardPassed = true
                coordinator.setSegmentIndex(coordinator.currentSegmentIndex + 1)
            }
        }

        assertTrue(finished)
        assertFalse("stale STATE_ENDED for the outgoing player must be rejected", reentrantGuardPassed)
        assertEquals("segment index must advance exactly once, not twice", 5, coordinator.currentSegmentIndex)
        assertEquals(1, coordinator.activePlayerIndex)
        assertFalse(coordinator.isCrossfading)

        assertTrue(coordinator.shouldHandleTrackEnded(endedPlayerIndex = 1))
    }

    @Test
    fun testCrossfadeFinishLatchRejectsDirectReentrantFinishCall() {
        val coordinator = CrossfadeFinishCoordinator(startSegmentIndex = 2)
        coordinator.startCrossfade()

        var innerTearDownRan = false
        val outerFinished = coordinator.finishCrossfade {
            val innerFinished = coordinator.finishCrossfade { innerTearDownRan = true }
            assertFalse(innerFinished)
        }

        assertTrue(outerFinished)
        assertFalse(innerTearDownRan)
        assertEquals("segment index must advance exactly once", 3, coordinator.currentSegmentIndex)
        assertEquals(1, coordinator.activePlayerIndex)
    }

    @Test
    fun testManualJumpFadeDuration() {
        val whilePaused = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration = 2.0,
            targetSegmentDuration = 60.0,
            isAutoPauseEnabled = false,
            isPlaying = false
        )
        assertEquals(0.0, whilePaused, 0.0001)

        val autoPauseEnabled = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration = 2.0,
            targetSegmentDuration = 60.0,
            isAutoPauseEnabled = true,
            isPlaying = true
        )
        assertEquals(0.0, autoPauseEnabled, 0.0001)

        val settingZero = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration = 0.0,
            targetSegmentDuration = 60.0,
            isAutoPauseEnabled = false,
            isPlaying = true
        )
        assertEquals(0.0, settingZero, 0.0001)

        val normal = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration = 2.0,
            targetSegmentDuration = 60.0,
            isAutoPauseEnabled = false,
            isPlaying = true
        )
        assertEquals(2.0, normal, 0.0001)

        val clampedByHalfSegment = CrossfadeCalculator.manualJumpFadeDuration(
            requestedDuration = 15.0,
            targetSegmentDuration = 20.0,
            isAutoPauseEnabled = false,
            isPlaying = true
        )
        assertEquals(10.0, clampedByHalfSegment, 0.0001)
    }

    @Test
    fun testManualTailVolume() {
        val fullStartAtZero = CrossfadeCalculator.manualTailVolume(startVolume = 1.0f, progress = 0.0)
        assertEquals(1.0f, fullStartAtZero, 0.0001f)

        val partialStartAtZero = CrossfadeCalculator.manualTailVolume(startVolume = 0.3f, progress = 0.0)
        assertEquals(0.3f, partialStartAtZero, 0.0001f)

        val fullStartAtEnd = CrossfadeCalculator.manualTailVolume(startVolume = 1.0f, progress = 1.0)
        assertEquals(0.0f, fullStartAtEnd, 0.0001f)

        val partialStartAtEnd = CrossfadeCalculator.manualTailVolume(startVolume = 0.3f, progress = 1.0)
        assertEquals(0.0f, partialStartAtEnd, 0.0001f)

        val startVolumes = listOf(0.1f, 0.3f, 0.6f, 1.0f)
        val progressPoints = listOf(0.0, 0.1, 0.25, 0.5, 0.75, 0.9, 1.0)
        for (start in startVolumes) {
            for (p in progressPoints) {
                val v = CrossfadeCalculator.manualTailVolume(start, p)
                assertTrue(
                    "manualTailVolume($start, $p) = $v must never exceed startVolume $start",
                    v <= start + 0.0001f
                )
            }
        }
    }

    @Test
    fun testCrossfadeCoordinatorSwapForManualJumpRejectsOldPlayerTrackEnded() {
        val coordinator = CrossfadeFinishCoordinator(startSegmentIndex = 3)
        assertEquals(0, coordinator.activePlayerIndex)

        coordinator.swapActivePlayerForManualJump(segmentIndex = 5)

        assertEquals(5, coordinator.currentSegmentIndex)
        assertEquals(1, coordinator.activePlayerIndex)
        assertFalse(coordinator.isCrossfading)

        assertFalse(
            "old player's stale track-ended must be rejected after a manual jump swap",
            coordinator.shouldHandleTrackEnded(endedPlayerIndex = 0)
        )
        assertTrue(
            "new active player's track-ended must be accepted",
            coordinator.shouldHandleTrackEnded(endedPlayerIndex = 1)
        )
    }

    @Test
    fun testCrossfadeFinishNoOpWhenNotCrossfading() {
        val coordinator = CrossfadeFinishCoordinator(startSegmentIndex = 0)
        var tearDownRan = false

        val finished = coordinator.finishCrossfade { tearDownRan = true }

        assertFalse(finished)
        assertFalse(tearDownRan)
        assertEquals(0, coordinator.currentSegmentIndex)
        assertEquals(0, coordinator.activePlayerIndex)
    }

    @Test
    fun testCrossfadeHandoverElapsedAndVolumesMatchPreHandover() {
        val progress = 0.3
        val effectiveDuration = 10.0

        val elapsed = CrossfadeCalculator.crossfadeHandoverElapsed(progress, effectiveDuration)
        assertEquals(3.0, elapsed, 0.0001)

        val recomputedProgress = elapsed / effectiveDuration
        val (preHandoverFadeOut, preHandoverFadeIn) = CrossfadeCalculator.calculateEqualPowerVolumes(progress)
        val tailVolume = CrossfadeCalculator.manualTailVolume(startVolume = 1.0f, progress = recomputedProgress)
        val (_, newActiveVolume) = CrossfadeCalculator.calculateEqualPowerVolumes(recomputedProgress)

        assertEquals("尾巴音量要與接手前的舊曲淡出音量相同", preHandoverFadeOut, tailVolume, 0.0001f)
        assertEquals("新 active 音量要與接手前的淡入音量相同", preHandoverFadeIn, newActiveVolume, 0.0001f)

        val clampedNegative = CrossfadeCalculator.crossfadeHandoverElapsed(-0.5, effectiveDuration)
        assertEquals(0.0, clampedNegative, 0.0001)

        val clampedOver = CrossfadeCalculator.crossfadeHandoverElapsed(1.8, effectiveDuration)
        assertEquals(effectiveDuration, clampedOver, 0.0001)
    }

    @Test
    fun testIncomingLouderBecomesTail() {
        assertTrue(
            "淡入軌音量較大時，淡入軌應該當尾巴",
            CrossfadeCalculator.isIncomingTrackTheTail(activeVolume = 0.4f, incomingVolume = 0.9f)
        )
        assertFalse(
            "淡出軌（active）音量較大或相等時，active 應該當尾巴，不是 incoming",
            CrossfadeCalculator.isIncomingTrackTheTail(activeVolume = 0.9f, incomingVolume = 0.4f)
        )
        assertFalse(
            "音量相等時不翻轉，active 當尾巴",
            CrossfadeCalculator.isIncomingTrackTheTail(activeVolume = 0.5f, incomingVolume = 0.5f)
        )
    }

    @Test
    fun testCoordinatorResolveManualJumpDuringCrossfadeNoFlipRejectsOldActiveTrackEnded() {
        val coordinator = CrossfadeFinishCoordinator(startSegmentIndex = 2)
        coordinator.startCrossfade()
        assertEquals(0, coordinator.activePlayerIndex)

        val tailPlayerIndex = coordinator.resolveManualJumpDuringCrossfade(segmentIndex = 9, flipActivePlayer = false)

        assertEquals("沒有翻轉時，尾巴應該是原本的 incoming（index 1）", 1, tailPlayerIndex)
        assertEquals(0, coordinator.activePlayerIndex)
        assertEquals(9, coordinator.currentSegmentIndex)
        assertFalse(coordinator.isCrossfading)

        assertTrue(
            "沒有翻轉時，原本的 active（index 0）現在載入新目標，track-ended 仍要接受",
            coordinator.shouldHandleTrackEnded(endedPlayerIndex = 0)
        )
        assertFalse(
            "沒有翻轉時，尾巴（原本的 incoming，index 1）的 track-ended 要被拒絕",
            coordinator.shouldHandleTrackEnded(endedPlayerIndex = 1)
        )
    }

    @Test
    fun testCoordinatorResolveManualJumpDuringCrossfadeWithFlip() {
        val coordinator = CrossfadeFinishCoordinator(startSegmentIndex = 4)
        coordinator.startCrossfade()
        assertEquals(0, coordinator.activePlayerIndex)

        val tailPlayerIndex = coordinator.resolveManualJumpDuringCrossfade(segmentIndex = 7, flipActivePlayer = true)

        assertEquals("翻轉時，尾巴應該是原本的 active（index 0）", 0, tailPlayerIndex)
        assertEquals(1, coordinator.activePlayerIndex)
        assertEquals(7, coordinator.currentSegmentIndex)
        assertFalse(coordinator.isCrossfading)

        assertFalse(
            "翻轉後，舊 active（index 0，現在是尾巴）的 track-ended 要被拒絕",
            coordinator.shouldHandleTrackEnded(endedPlayerIndex = 0)
        )
        assertTrue(
            "翻轉後，新 active（index 1）的 track-ended 要接受",
            coordinator.shouldHandleTrackEnded(endedPlayerIndex = 1)
        )
    }

    @Test
    fun testHapticFeedbackManagerResolvesHostFromApplicationContextNotActivityContext() {
        val appContext = object : android.content.ContextWrapper(null) {}
        val activityLikeContext = object : android.content.ContextWrapper(null) {
            override fun getApplicationContext(): android.content.Context = appContext
        }

        val resolved = HapticFeedbackManager.resolveVibratorHostContext(activityLikeContext)

        assertSame(
            "must resolve the system-service host via context.applicationContext",
            appContext,
            resolved
        )
        assertNotSame(
            "must NOT resolve the system-service host as the raw (possibly Activity) context",
            activityLikeContext,
            resolved
        )
    }

    @Test
    fun testSynchronizedOnceCacheComputesExactlyOnceUnderConcurrency() {
        val cache = SynchronizedOnceCache<String>()
        val computeCallCount = java.util.concurrent.atomic.AtomicInteger(0)
        val readyCount = java.util.concurrent.atomic.AtomicInteger(0)
        val startLatch = java.util.concurrent.CountDownLatch(1)
        val results = java.util.concurrent.ConcurrentLinkedQueue<String?>()
        val threadCount = 16

        val threads = (1..threadCount).map {
            Thread {
                readyCount.incrementAndGet()
                startLatch.await()
                val value = cache.getOrCompute {
                    computeCallCount.incrementAndGet()
                    Thread.sleep(5)
                    "resolved"
                }
                results.add(value)
            }
        }
        threads.forEach { it.start() }
        while (readyCount.get() < threadCount) Thread.sleep(1)
        startLatch.countDown()
        threads.forEach { it.join(5_000) }

        assertEquals("compute() must only run once despite concurrent first access", 1, computeCallCount.get())
        assertEquals(threadCount, results.size)
        val distinctResults = results.filterNotNull().toSet()
        assertEquals("every thread must observe the same cached value", 1, distinctResults.size)
        assertEquals("resolved", distinctResults.first())
    }

    @Test
    fun testSynchronizedOnceCacheResetAllowsRecomputation() {
        val cache = SynchronizedOnceCache<String>()
        val computeCallCount = java.util.concurrent.atomic.AtomicInteger(0)

        val first = cache.getOrCompute { computeCallCount.incrementAndGet(); "a" }
        val second = cache.getOrCompute { computeCallCount.incrementAndGet(); "b" }
        cache.reset()
        val third = cache.getOrCompute { computeCallCount.incrementAndGet(); "c" }

        assertEquals("a", first)
        assertEquals("a", second)
        assertEquals("c", third)
        assertEquals(2, computeCallCount.get())
    }

    @Test
    fun testDeviceTransferResultModel() {
        val failRes = com.fitnessrider.auth.DeviceTransferResult(
            success = false,
            message = "換機次數受限",
            remainingCooldownDays = 15
        )
        assertFalse(failRes.success)
        assertEquals(15, failRes.remainingCooldownDays)
        assertNull(failRes.planType)

        val successRes = com.fitnessrider.auth.DeviceTransferResult(
            success = true,
            message = "設備轉移成功！",
            planType = "專業年繳版 (VIP)",
            remainingDays = 365
        )
        assertTrue(successRes.success)
        assertNull(successRes.remainingCooldownDays)
        assertEquals("專業年繳版 (VIP)", successRes.planType)
        assertEquals(365, successRes.remainingDays)
    }

    @Test
    fun testDeviceTransferCooldownDaysCalculation() {
        val oneDayMs = 86_400_000L
        val lastTransferMs = 1775000000_000L

        val twelveDaysLater = lastTransferMs + (12 * oneDayMs)
        val elapsedDays1 = (twelveDaysLater - lastTransferMs).toDouble() / oneDayMs
        val remaining1 = Math.max(0, Math.ceil(30.0 - elapsedDays1).toInt())
        assertEquals(18, remaining1)

        val almostEnd = lastTransferMs + (29.2 * oneDayMs).toLong()
        val elapsedDays2 = (almostEnd - lastTransferMs).toDouble() / oneDayMs
        val remaining2 = Math.max(0, Math.ceil(30.0 - elapsedDays2).toInt())
        assertEquals(1, remaining2)

        val afterCooldown = lastTransferMs + (30.5 * oneDayMs).toLong()
        val elapsedDays3 = (afterCooldown - lastTransferMs).toDouble() / oneDayMs
        val remaining3 = Math.max(0, Math.ceil(30.0 - elapsedDays3).toInt())
        assertEquals(0, remaining3)
    }

    @Test
    fun testDeviceTransferSuccessUnlocksVip() {
        val fakePrefs = FakeSharedPreferences()
        val mockContext = MockContext(fakePrefs)
        val manager = VersionLifecycleManager

        val firstLaunchTime = 1700000000_000L
        fakePrefs.edit().putLong(manager.KEY_FIRST_LAUNCH_TIME, firstLaunchTime).apply()

        val futureTime = 1800000000_000L
        assertTrue(manager.isExpired(mockContext, overrideCurrentTimeMs = futureTime))

        val expiresAtIso = java.time.Instant.ofEpochMilli(futureTime + 365L * 86_400_000L).toString()
        manager.activateVipFromServer(mockContext, expiresAtIso)
        assertTrue(manager.isVipActive(mockContext, overrideCurrentTimeMs = futureTime))
        assertFalse(manager.isExpired(mockContext, overrideCurrentTimeMs = futureTime))
    }

    @Test
    fun testSegmentReorderAndDeleteReindexesOrderIndex() {
        fun seg(title: String, orderIndex: Int) = WorkoutSegment(title = title, orderIndex = orderIndex)
        val segments = listOf(seg("A", 0), seg("B", 1), seg("C", 2), seg("D", 3))

        val moved = segmentsAfterMove(segments, 0, 2)
        assertEquals(listOf("B", "C", "A", "D"), moved.map { it.title })
        assertEquals(listOf(0, 1, 2, 3), moved.map { it.orderIndex })

        val removed = segmentsAfterRemoval(segments, 1)
        assertEquals(listOf("A", "C", "D"), removed.map { it.title })
        assertEquals(listOf(0, 1, 2), removed.map { it.orderIndex })

        val shuffled = listOf(seg("X", 9), seg("Y", 4))
        val reindexed = reindexedSegments(shuffled)
        assertEquals(listOf(0, 1), reindexed.map { it.orderIndex })
    }

    @Test
    fun testSegmentMoveAndRemovalOutOfRangeIsNoOp() {
        fun seg(title: String, orderIndex: Int) = WorkoutSegment(title = title, orderIndex = orderIndex)
        val segments = listOf(seg("A", 0), seg("B", 1), seg("C", 2))

        val firstUpNoOp = segmentsAfterMove(segments, 0, -1)
        assertEquals(segments, firstUpNoOp)
        val lastDownNoOp = segmentsAfterMove(segments, segments.lastIndex, 1)
        assertEquals(segments, lastDownNoOp)

        assertEquals(segments, segmentsAfterRemoval(segments, 5))
        assertEquals(segments, segmentsAfterRemoval(segments, -1))
    }

    @Test
    fun testSelectedSegmentIndexTracksMoveAndRemoval() {
        assertEquals(1, selectedIndexAfterMove(0, 0, 1))
        assertEquals(0, selectedIndexAfterMove(1, 0, 1))
        assertEquals(3, selectedIndexAfterMove(3, 0, 1))

        assertEquals(1, selectedIndexAfterRemoval(2, 0, 2))
        assertEquals(0, selectedIndexAfterRemoval(0, 2, 2))
        assertEquals(0, selectedIndexAfterRemoval(0, 0, 0))
        assertTrue(selectedIndexAfterRemoval(0, 0, 0) >= 0)
    }

    @Test
    fun testHudRequestedOrientationLocksLandscapeOnlyInHud() {
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, hudRequestedOrientation(true))
        assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, hudRequestedOrientation(false))
    }

    @Test
    fun testPlaylistSearchIndicesReturnsOriginalIndices() {
        val titles = listOf("I Swear--All-4-One", "Like a virgin-Madonna", "飛輪暖身", "La Bamba", "I Swear--All-4-One")
        assertEquals(listOf(0, 1, 2, 3, 4), playlistSearchIndices(titles, ""))
        assertEquals(listOf(0, 1, 2, 3, 4), playlistSearchIndices(titles, "   "))
        assertEquals(listOf(1), playlistSearchIndices(titles, "MADONNA"))
        assertEquals(listOf(2), playlistSearchIndices(titles, "暖身"))
        assertEquals(listOf(3), playlistSearchIndices(titles, "  bamba "))
        assertEquals(emptyList<Int>(), playlistSearchIndices(titles, "Queen"))
        assertEquals(listOf(0, 4), playlistSearchIndices(titles, "swear"))
    }

    @Test
    fun testPlaylistAutoScrollTargetKeepsPreviousSongAboveCurrent() {
        assertEquals(0, playlistAutoScrollTarget(0, false))
        assertEquals(0, playlistAutoScrollTarget(1, false))
        assertEquals(41, playlistAutoScrollTarget(42, false))
        assertEquals(null, playlistAutoScrollTarget(42, true))
    }

    @Test
    fun testHudScaleClampsAroundSixHundredFortyBase() {
        assertEquals(1.0f, hudScale(640f, 2000f), 0.0001f)
        assertEquals(1.11f, hudScale(710.4f, 2000f), 0.0001f)
        assertEquals(0.7f, hudScale(330f, 2000f), 0.0001f)
        assertEquals(1.6f, hudScale(2000f, 3000f), 0.0001f)
        assertEquals(1.2f, hudScale(768f, 2000f), 0.0001f)
        assertEquals(1180f / 1220f, hudScale(760f, 1180f), 0.0001f)
        assertEquals(0.7f, hudScale(2000f, 500f), 0.0001f)
        assertEquals(1.0f, hudScale(800f, 1220f), 0.0001f)
    }

    @Test
    fun testRateStepForSwipeHorizontalPastThreshold() {
        assertEquals(1, rateStepForSwipe(dx = 80f, dy = 0f, threshold = 60f))
        assertEquals(-1, rateStepForSwipe(dx = -80f, dy = 0f, threshold = 60f))
        assertEquals(1, rateStepForSwipe(dx = 500f, dy = 0f, threshold = 60f))
    }

    @Test
    fun testRateStepForSwipeBelowThresholdIsIgnored() {
        assertEquals(0, rateStepForSwipe(dx = 40f, dy = 0f, threshold = 60f))
        assertEquals(0, rateStepForSwipe(dx = -59f, dy = 0f, threshold = 60f))
        assertEquals(0, rateStepForSwipe(dx = 60f, dy = 0f, threshold = 60f))
    }

    @Test
    fun testRateStepForSwipeVerticalDominantIsIgnored() {
        assertEquals(0, rateStepForSwipe(dx = 70f, dy = 90f, threshold = 60f))
        assertEquals(0, rateStepForSwipe(dx = -70f, dy = 100f, threshold = 60f))
        assertEquals(1, rateStepForSwipe(dx = 90f, dy = 70f, threshold = 60f))
    }

    @Test
    fun testSegmentStepForSwipeVerticalPastThreshold() {
        assertEquals(1, segmentStepForSwipe(dx = 0f, dy = 100f, threshold = 80f))
        assertEquals(-1, segmentStepForSwipe(dx = 0f, dy = -100f, threshold = 80f))
        assertEquals(0, segmentStepForSwipe(dx = 0f, dy = -60f, threshold = 80f))
        assertEquals(0, segmentStepForSwipe(dx = 0f, dy = -80f, threshold = 80f))
        assertEquals(0, segmentStepForSwipe(dx = 200f, dy = -100f, threshold = 80f))
    }

    @Test
    fun testRateAndSegmentSwipesAreMutuallyExclusive() {
        val rateThreshold = 60f
        val segmentThreshold = 80f
        val swipes = listOf(
            200f to 0f,
            -200f to 0f,
            0f to 200f,
            0f to -200f,
            100f to 120f,
            -100f to 120f,
            100f to -160f,
            160f to -100f
        )
        swipes.forEach { (dx, dy) ->
            val rate = rateStepForSwipe(dx, dy, rateThreshold)
            val segment = segmentStepForSwipe(dx, dy, segmentThreshold)
            org.junit.Assert.assertFalse(
                "同一次滑動 ($dx, $dy) 同時觸發了變速與換曲",
                rate != 0 && segment != 0
            )
        }
        assertEquals(0, rateStepForSwipe(100f, 120f, rateThreshold))
        assertEquals(0, segmentStepForSwipe(100f, 120f, segmentThreshold))
    }

    @Test
    fun testPaywallPricingMatchesSpecAndYearlySavingsArithmetic() {
        assertEquals(390, PaywallPricing.MONTHLY_PRICE_TWD)
        assertEquals(890, PaywallPricing.QUARTERLY_PRICE_TWD)
        assertEquals(2390, PaywallPricing.YEARLY_PRICE_TWD)
        assertEquals(2290, PaywallPricing.YEARLY_SAVINGS_TWD)
        assertEquals(
            PaywallPricing.MONTHLY_PRICE_TWD * 12 - PaywallPricing.YEARLY_PRICE_TWD,
            PaywallPricing.YEARLY_SAVINGS_TWD
        )
        assertEquals("NT$2,390", PaywallPricing.formatTwd(PaywallPricing.YEARLY_PRICE_TWD))
        assertEquals("NT$390", PaywallPricing.formatTwd(PaywallPricing.MONTHLY_PRICE_TWD))
        org.junit.Assert.assertTrue(PaywallPricing.YEARLY_BADGE_TEXT.contains("NT$2,290"))
    }

    @Test
    fun testRider3DFlagMatchesApplicationId() {
        org.junit.Assert.assertEquals(BuildConfig.APPLICATION_ID == "com.fitnessrider.rider3d", AppVariant.isRider3D)
    }

    private class FakeSharedPreferences : android.content.SharedPreferences {
        val data = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = data
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = data[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): android.content.SharedPreferences.Editor = EditorImpl(this)
        override fun registerOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener?) {}

        class EditorImpl(private val prefs: FakeSharedPreferences) : android.content.SharedPreferences.Editor {
            private val temp = mutableMapOf<String, Any?>()
            override fun putString(key: String?, value: String?) = apply { temp[key!!] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { temp[key!!] = values }
            override fun putInt(key: String?, value: Int) = apply { temp[key!!] = value }
            override fun putLong(key: String?, value: Long) = apply { temp[key!!] = value }
            override fun putFloat(key: String?, value: Float) = apply { temp[key!!] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { temp[key!!] = value }
            override fun remove(key: String?) = apply { temp[key!!] = null }
            override fun clear() = apply { temp.clear() }
            override fun commit(): Boolean { prefs.data.putAll(temp); return true }
            override fun apply() { prefs.data.putAll(temp) }
        }
    }

    private fun pulseEnvelope(bpm: Double, hopMs: Double = 10.0, seconds: Int = 60, hatLevel: Double = 0.0): FloatArray {
        val envelope = FloatArray((seconds * 1000 / hopMs).toInt()) { 0.01f + ((it * 7919) % 100) / 100f * 0.05f }
        val periodMs = 60_000.0 / bpm
        var beat = 0
        while (beat * periodMs < seconds * 1000) {
            for ((offset, level) in listOf(0.0 to 1.0, 0.5 to hatLevel)) {
                val position = (beat + offset) * periodMs / hopMs
                val base = position.toInt()
                val fraction = position - base
                for (k in 0 until 8) {
                    val decay = Math.exp(-k / 2.0)
                    if (base + k < envelope.size) envelope[base + k] += (level * (1 - fraction) * decay).toFloat()
                    if (base + k + 1 < envelope.size) envelope[base + k + 1] += (level * fraction * decay).toFloat()
                }
            }
            beat++
        }
        return envelope
    }

    @Test
    fun testEstimateBpmFromEnvelopeKnownTempos() {
        val analyzer = com.fitnessrider.audio.WaveformAnalyzer()
        for (bpm in listOf(90.0, 100.0, 120.0, 128.0, 140.0, 150.0)) {
            assertEquals("bpm $bpm", bpm, analyzer.estimateBpmFromEnvelope(pulseEnvelope(bpm), 10.0), 1.0)
            assertEquals("bpm $bpm with hats", bpm, analyzer.estimateBpmFromEnvelope(pulseEnvelope(bpm, hatLevel = 0.5), 10.0), 1.0)
        }
    }

    @Test
    fun testEstimateBpmFromEnvelopeHalfAndDoubleTime() {
        val analyzer = com.fitnessrider.audio.WaveformAnalyzer()
        val slow = analyzer.estimateBpmFromEnvelope(pulseEnvelope(70.0), 10.0)
        assertEquals(70.0, slow, 1.0)
        val ambiguous = analyzer.estimateBpmFromEnvelope(pulseEnvelope(70.0, hatLevel = 0.5), 10.0)
        assertTrue(Math.abs(ambiguous - 70.0) <= 1.0 || Math.abs(ambiguous - 140.0) <= 1.0)
        val tooFast = analyzer.estimateBpmFromEnvelope(pulseEnvelope(200.0), 10.0)
        assertTrue(tooFast in 65.0..175.0)
        assertTrue(Math.abs(tooFast - 100.0) <= 1.0 || Math.abs(tooFast - 133.3) <= 1.5)
        assertEquals(128.0, analyzer.estimateBpmFromEnvelope(FloatArray(100) { 0.5f }, 10.0), 0.0)
        assertEquals(128.0, analyzer.estimateBpmFromEnvelope(FloatArray(6000), 10.0), 0.0)
    }

    @Test
    fun testClickTrackPcmThroughEnergyAccumulator() {
        val sampleRate = 22050
        val channels = 2
        val bpm = 126.0
        val seconds = 60
        val frames = sampleRate * seconds
        val pcm = ShortArray(frames * channels)
        val beatFrames = sampleRate * 60.0 / bpm
        var beat = 0
        while (beat * beatFrames < frames) {
            val start = (beat * beatFrames).toInt()
            for (k in 0 until 600) {
                if (start + k >= frames) break
                val value = (Math.sin(k * 0.3) * Math.exp(-k / 150.0) * 20000).toInt().toShort()
                pcm[(start + k) * channels] = value
                pcm[(start + k) * channels + 1] = value
            }
            beat++
        }
        val accumulator = com.fitnessrider.audio.EnergyEnvelopeAccumulator(sampleRate, channels)
        var offset = 0
        while (offset < pcm.size) {
            val end = minOf(pcm.size, offset + 4097)
            accumulator.add(java.nio.ShortBuffer.wrap(pcm, offset, end - offset))
            offset = end
        }
        val envelope = accumulator.toArray()
        assertTrue(envelope.size in 6000..6030)
        val detected = com.fitnessrider.audio.WaveformAnalyzer().estimateBpmFromEnvelope(envelope, accumulator.hopMs)
        assertEquals(bpm, detected, 1.0)
    }

    private fun id3Tag(version: Int, frames: List<ByteArray>, extendedHeader: ByteArray = ByteArray(0), padding: Int = 0): ByteArray {
        val body = frames.fold(extendedHeader) { acc, frame -> acc + frame } + ByteArray(padding)
        val size = body.size
        val syncsafe = byteArrayOf(((size shr 21) and 0x7F).toByte(), ((size shr 14) and 0x7F).toByte(), ((size shr 7) and 0x7F).toByte(), (size and 0x7F).toByte())
        val flags = if (extendedHeader.isNotEmpty()) 0x40 else 0
        return "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, flags.toByte()) + syncsafe + body
    }

    private fun id3Frame(version: Int, id: String, payload: ByteArray): ByteArray {
        val size = payload.size
        val sizeBytes = if (version == 4) {
            byteArrayOf(((size shr 21) and 0x7F).toByte(), ((size shr 14) and 0x7F).toByte(), ((size shr 7) and 0x7F).toByte(), (size and 0x7F).toByte())
        } else {
            byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())
        }
        return id.toByteArray(Charsets.ISO_8859_1) + sizeBytes + byteArrayOf(0, 0) + payload
    }

    @Test
    fun testId3BpmReaderParsesTbpm() {
        val title = id3Frame(3, "TIT2", byteArrayOf(0) + "Song".toByteArray())
        val v23 = id3Tag(3, listOf(title, id3Frame(3, "TBPM", byteArrayOf(0) + "128".toByteArray())), padding = 16)
        assertEquals(128.0, com.fitnessrider.audio.Id3BpmReader.parse(v23)!!, 0.0)

        val v24 = id3Tag(4, listOf(title, id3Frame(4, "TBPM", byteArrayOf(3) + "127.5".toByteArray())))
        assertEquals(127.5, com.fitnessrider.audio.Id3BpmReader.parse(v24)!!, 0.0)

        val utf16 = id3Tag(3, listOf(id3Frame(3, "TBPM", byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + "140".toByteArray(Charsets.UTF_16LE) + byteArrayOf(0, 0))))
        assertEquals(140.0, com.fitnessrider.audio.Id3BpmReader.parse(utf16)!!, 0.0)

        val extended = id3Tag(4, listOf(id3Frame(4, "TBPM", byteArrayOf(0) + "100".toByteArray())), extendedHeader = byteArrayOf(0, 0, 0, 6, 1, 0))
        assertEquals(100.0, com.fitnessrider.audio.Id3BpmReader.parse(extended)!!, 0.0)

        assertEquals(128.0, com.fitnessrider.audio.Id3BpmReader.read(java.io.ByteArrayInputStream(v23 + ByteArray(100)))!!, 0.0)
    }

    @Test
    fun testId3BpmReaderRejectsMissingOrInvalidTags() {
        val title = id3Frame(3, "TIT2", byteArrayOf(0) + "Song".toByteArray())
        assertNull(com.fitnessrider.audio.Id3BpmReader.parse(id3Tag(3, listOf(title), padding = 8)))
        assertNull(com.fitnessrider.audio.Id3BpmReader.parse(id3Tag(3, listOf(id3Frame(3, "TBPM", byteArrayOf(0) + "fast".toByteArray())))))
        assertNull(com.fitnessrider.audio.Id3BpmReader.parse(id3Tag(3, listOf(id3Frame(3, "TBPM", byteArrayOf(0) + "0".toByteArray())))))
        assertNull(com.fitnessrider.audio.Id3BpmReader.parse(id3Tag(3, listOf(id3Frame(3, "TBPM", byteArrayOf(0) + "999".toByteArray())))))
        assertNull(com.fitnessrider.audio.Id3BpmReader.parse("RIFFxxxxxxxxxxxx".toByteArray()))
        assertNull(com.fitnessrider.audio.Id3BpmReader.read(java.io.ByteArrayInputStream(ByteArray(3))))
        assertNull(com.fitnessrider.audio.Id3BpmReader.read(java.io.ByteArrayInputStream("ID3".toByteArray() + byteArrayOf(3, 0, 0, 0, 0, 0, 0))))
    }

    private class MockContext(private val prefs: android.content.SharedPreferences) : android.content.ContextWrapper(null) {
        override fun getSharedPreferences(name: String?, mode: Int): android.content.SharedPreferences = prefs
        override fun getApplicationContext(): android.content.Context = this
    }

    @Test
    fun testRenamedSegmentTitle() {
        assertEquals("新名稱", renamedSegmentTitle("舊名稱", "  新名稱  "))
        assertEquals("舊名稱", renamedSegmentTitle("舊名稱", "   "))
        assertEquals("舊名稱", renamedSegmentTitle("舊名稱", ""))
        assertEquals("Song", renamedSegmentTitle("舊名稱", "Song"))
    }

    @Test
    fun testQuickTrackInfoSelectionRules() {
        assertEquals(
            QuickTrackInfo(200_000, 120.0),
            quickTrackInfo(200_000, 120.0, true, 199_000, 100.0)
        )
        assertEquals(
            QuickTrackInfo(200_000, 100.0),
            quickTrackInfo(200_000, 120.0, false, 199_000, 100.0)
        )
        assertEquals(
            QuickTrackInfo(200_000, 128.0),
            quickTrackInfo(200_000, 120.0, false, 199_000, null)
        )
        assertEquals(
            QuickTrackInfo(199_000, 128.0),
            quickTrackInfo(null, null, false, 199_000, null)
        )
        assertEquals(
            QuickTrackInfo(300_000, 128.0),
            quickTrackInfo(null, null, false, null, null)
        )
        assertEquals(
            QuickTrackInfo(300_000, 128.0),
            quickTrackInfo(null, null, false, 0, null)
        )
        assertEquals(
            QuickTrackInfo(300_000, 128.0),
            quickTrackInfo(null, null, false, -5, null)
        )
    }

    @Test
    fun testIsDecodeStalled() {
        assertFalse(isDecodeStalled(lastProgressAtMs = 1_000L, nowMs = 1_000L))
        assertFalse(isDecodeStalled(lastProgressAtMs = 1_000L, nowMs = 10_999L))
        assertTrue(isDecodeStalled(lastProgressAtMs = 1_000L, nowMs = 11_000L))
        assertTrue(isDecodeStalled(lastProgressAtMs = 1_000L, nowMs = 600_000L))
        assertFalse(isDecodeStalled(lastProgressAtMs = 50_000L, nowMs = 1_000L))
    }

    @Test
    fun testSoleNonBrowserPackage() {
        val browsers = setOf("com.browser.a", "com.browser.b")
        assertEquals("com.stream.app", soleNonBrowserPackage(listOf("com.stream.app", "com.browser.a"), browsers))
        assertNull(soleNonBrowserPackage(listOf("com.browser.a", "com.browser.b"), browsers))
        assertNull(soleNonBrowserPackage(listOf("com.stream.one", "com.stream.two"), browsers))
        assertNull(soleNonBrowserPackage(emptyList(), browsers))
        assertEquals(
            "com.stream.app",
            soleNonBrowserPackage(listOf("com.stream.app", "com.stream.app", "com.browser.a"), browsers)
        )
    }

    @Test
    fun testShouldAutoStartOnHudEntry() {
        assertEquals(true, shouldAutoStartOnHudEntry(false, true, false))
        assertEquals(true, shouldAutoStartOnHudEntry(false, false, false))
        assertEquals(true, shouldAutoStartOnHudEntry(true, false, false))
        assertEquals(false, shouldAutoStartOnHudEntry(true, true, false))
        assertEquals(true, shouldAutoStartOnHudEntry(true, true, true))
    }

    @Test
    fun testStreamingFollowDebounceConstant() {
        assertEquals(800L, STREAMING_FOLLOW_DEBOUNCE_MS)
    }

    @Test
    fun testStreamingFollowInitialSignalDoesNotAct() {
        val (onState, onAction) = streamingFollowStep(null, true, 1_000L)
        assertEquals(StreamingFollowState(true, null), onState)
        assertEquals(StreamingFollowAction.NONE, onAction)
        val (offState, offAction) = streamingFollowStep(null, false, 1_000L)
        assertEquals(StreamingFollowState(false, null), offState)
        assertEquals(StreamingFollowAction.NONE, offAction)
    }

    @Test
    fun testStreamingFollowChangeShorterThanDebounceDoesNotAct() {
        val (first, firstAction) = streamingFollowStep(StreamingFollowState(false, null), true, 1_000L)
        assertEquals(StreamingFollowAction.NONE, firstAction)
        val (second, secondAction) = streamingFollowStep(first, true, 1_799L)
        assertEquals(StreamingFollowAction.NONE, secondAction)
        assertEquals(false, second.signal)
    }

    @Test
    fun testStreamingFollowPlaysWhenSignalTurnsOnForDebounce() {
        val (pending, _) = streamingFollowStep(StreamingFollowState(false, null), true, 1_000L)
        val (settled, action) = streamingFollowStep(pending, true, 1_800L)
        assertEquals(StreamingFollowAction.PLAY, action)
        assertEquals(StreamingFollowState(true, null), settled)
    }

    @Test
    fun testStreamingFollowPausesWhenSignalTurnsOffForDebounce() {
        val (pending, _) = streamingFollowStep(StreamingFollowState(true, null), false, 5_000L)
        val (settled, action) = streamingFollowStep(pending, false, 5_800L)
        assertEquals(StreamingFollowAction.PAUSE, action)
        assertEquals(StreamingFollowState(false, null), settled)
    }

    @Test
    fun testStreamingFollowJitterThatReturnsDoesNotAct() {
        val (pending, _) = streamingFollowStep(StreamingFollowState(false, null), true, 1_000L)
        val (returned, returnedAction) = streamingFollowStep(pending, false, 1_300L)
        assertEquals(StreamingFollowAction.NONE, returnedAction)
        assertEquals(StreamingFollowState(false, null), returned)
        val (again, againAction) = streamingFollowStep(returned, true, 1_400L)
        assertEquals(StreamingFollowAction.NONE, againAction)
        val (_, lateAction) = streamingFollowStep(again, true, 1_900L)
        assertEquals(StreamingFollowAction.NONE, lateAction)
    }

    @Test
    fun testStreamingFollowActsOnlyOncePerChange() {
        val (settled, _) = streamingFollowStep(StreamingFollowState(true, 1_000L), true, 1_800L)
        val (_, repeatAction) = streamingFollowStep(settled, true, 2_000L)
        assertEquals(StreamingFollowAction.NONE, repeatAction)
    }

    private fun streamingSegments(vararg titles: String): List<WorkoutSegment> =
        titles.map { WorkoutSegment(title = it, musicFileName = "") }

    @Test
    fun testSegmentIndexForNowPlayingUniqueMatch() {
        val segments = streamingSegments("A", "B", "C")
        assertEquals(2, segmentIndexForNowPlaying("C", segments, 0))
        assertEquals(0, segmentIndexForNowPlaying("A", segments, 2))
    }

    @Test
    fun testSegmentIndexForNowPlayingDuplicatePrefersNearestAfter() {
        val segments = streamingSegments("A", "B", "A", "C", "A")
        assertEquals(2, segmentIndexForNowPlaying("A", segments, 1))
        assertEquals(4, segmentIndexForNowPlaying("A", segments, 3))
    }

    @Test
    fun testSegmentIndexForNowPlayingFallsBackToNearestBefore() {
        val segments = streamingSegments("A", "B", "A", "C")
        assertEquals(2, segmentIndexForNowPlaying("A", segments, 3))
    }

    @Test
    fun testSegmentIndexForNowPlayingKeepsCurrentWhenItMatches() {
        val segments = streamingSegments("A", "B", "A")
        assertEquals(2, segmentIndexForNowPlaying("A", segments, 2))
        assertEquals(0, segmentIndexForNowPlaying("A", segments, 0))
    }

    @Test
    fun testSegmentIndexForNowPlayingNoMatch() {
        val segments = streamingSegments("A", "B")
        assertNull(segmentIndexForNowPlaying("Z", segments, 0))
        assertNull(segmentIndexForNowPlaying(null, segments, 0))
        assertNull(segmentIndexForNowPlaying("", segments, 0))
        assertNull(segmentIndexForNowPlaying("   ", streamingSegments("", "A"), 0))
    }

    @Test
    fun testSegmentIndexForNowPlayingIgnoresCaseAndWhitespace() {
        val segments = streamingSegments("  Shape Of You ", "B")
        assertEquals(0, segmentIndexForNowPlaying(" shape of YOU", segments, 1))
    }

    @Test
    fun testSegmentIndexForNowPlayingSkipsNonStreamingSegments() {
        val segments = listOf(
            WorkoutSegment(title = "A", musicFileName = "a.mp3"),
            WorkoutSegment(title = "A", musicFileName = "")
        )
        assertEquals(1, segmentIndexForNowPlaying("A", segments, 0))
        assertNull(segmentIndexForNowPlaying("A", listOf(segments[0]), 0))
    }

    @Test
    fun testShouldFollowTrackChangeOnlyOnRealChange() {
        assertFalse(shouldFollowTrackChange(null, "A"))
        assertFalse(shouldFollowTrackChange("A", null))
        assertFalse(shouldFollowTrackChange("A", " a "))
        assertFalse(shouldFollowTrackChange("A", ""))
        assertTrue(shouldFollowTrackChange("A", "B"))
    }

    @Test
    fun testShouldResyncClock() {
        assertFalse(shouldResyncClock(10.0, 11.5))
        assertFalse(shouldResyncClock(10.0, 8.5))
        assertTrue(shouldResyncClock(10.0, 11.6))
        assertTrue(shouldResyncClock(10.0, 8.4))
    }

    @Test
    fun testShouldResyncToPlayerPositionWithinDurationAndBeyondThreshold() {
        assertTrue(shouldResyncToPlayerPosition(10.0, 30.0, 206.0))
        assertTrue(shouldResyncToPlayerPosition(10.0, 206.0, 206.0))
        assertTrue(shouldResyncToPlayerPosition(100.0, 0.0, 206.0))
    }

    @Test
    fun testShouldNotResyncToPlayerPositionBeyondDuration() {
        assertFalse(shouldResyncToPlayerPosition(10.0, 231.0, 206.0))
        assertFalse(shouldResyncToPlayerPosition(10.0, 206.1, 206.0))
    }

    @Test
    fun testShouldNotResyncToPlayerPositionWhenNegativeOrUnknown() {
        assertFalse(shouldResyncToPlayerPosition(10.0, -1.0, 206.0))
        assertFalse(shouldResyncToPlayerPosition(10.0, null, 206.0))
    }

    @Test
    fun testShouldNotResyncToPlayerPositionWithinThreshold() {
        assertFalse(shouldResyncToPlayerPosition(10.0, 11.5, 206.0))
        assertFalse(shouldResyncToPlayerPosition(10.0, 8.5, 206.0))
    }

    @Test
    fun testEstimatedPlaybackPositionWhilePlaying() {
        assertEquals(12_000L, estimatedPlaybackPositionMs(10_000L, 1_000L, 1f, true, 3_000L))
        assertEquals(14_000L, estimatedPlaybackPositionMs(10_000L, 1_000L, 2f, true, 3_000L))
        assertEquals(12_000L, estimatedPlaybackPositionMs(10_000L, 1_000L, 0f, true, 3_000L))
    }

    @Test
    fun testEstimatedPlaybackPositionWhenNotPlayingOrUnknown() {
        assertEquals(10_000L, estimatedPlaybackPositionMs(10_000L, 1_000L, 1f, false, 9_000L))
        assertNull(estimatedPlaybackPositionMs(-1L, 1_000L, 1f, true, 3_000L))
        assertEquals(10_000L, estimatedPlaybackPositionMs(10_000L, 0L, 1f, true, 3_000L))
        assertEquals(10_000L, estimatedPlaybackPositionMs(10_000L, 5_000L, 1f, true, 3_000L))
    }

    @Test
    fun testSelectStreamingSessionExcludesOwnPackage() {
        val own = StreamingSessionCandidate("com.fitnessrider", true)
        val other = StreamingSessionCandidate("com.spotify.music", false)
        assertEquals(1, selectStreamingSessionIndex(listOf(own, other), "com.fitnessrider"))
        assertNull(selectStreamingSessionIndex(listOf(own), "com.fitnessrider"))
        assertNull(selectStreamingSessionIndex(emptyList(), "com.fitnessrider"))
    }

    @Test
    fun testSelectStreamingSessionPrefersPlaying() {
        val paused = StreamingSessionCandidate("com.kkbox", false)
        val playing = StreamingSessionCandidate("com.spotify.music", true)
        assertEquals(1, selectStreamingSessionIndex(listOf(paused, playing), "com.fitnessrider"))
        assertEquals(0, selectStreamingSessionIndex(listOf(paused, paused.copy(packageName = "x")), "com.fitnessrider"))
    }

    @Test
    fun testSanitizedStreamingDurationMs() {
        assertEquals(215_000, sanitizedStreamingDurationMs(214_800L))
        assertEquals(3_600_000, sanitizedStreamingDurationMs(3_600_000L))
        assertNull(sanitizedStreamingDurationMs(0L))
        assertNull(sanitizedStreamingDurationMs(-1L))
        assertNull(sanitizedStreamingDurationMs(400L))
        assertNull(sanitizedStreamingDurationMs(3_700_000L))
        assertNull(sanitizedStreamingDurationMs(Long.MAX_VALUE))
    }

    @Test
    fun testStreamingPreviousActionMatchesEnginePreviousSegment() {
        assertEquals(StreamingPreviousAction.SEEK_TO_START, streamingPreviousAction(3.5, 2))
        assertEquals(StreamingPreviousAction.SKIP_TO_PREVIOUS, streamingPreviousAction(3.0, 2))
        assertEquals(StreamingPreviousAction.SEEK_TO_START, streamingPreviousAction(1.0, 0))
    }

    @Test
    fun testStreamingFollowWithZeroDebounceActsImmediately() {
        val (initial, _) = streamingFollowStep(null, true, 1_000L, 0L)
        val (settled, action) = streamingFollowStep(initial, false, 1_050L, 0L)
        assertEquals(StreamingFollowAction.PAUSE, action)
        assertEquals(StreamingFollowState(false, null), settled)
        val (_, repeat) = streamingFollowStep(settled, false, 1_150L, 0L)
        assertEquals(StreamingFollowAction.NONE, repeat)
    }

    @Test
    fun testNormalizedRider3DBaseUrl() {
        assertEquals("http://192.168.0.115:8000", normalizedRider3DBaseUrl("192.168.0.115"))
        assertEquals("http://192.168.0.115:8000", normalizedRider3DBaseUrl("  192.168.0.115:8000  "))
        assertEquals("http://192.168.0.115:9000", normalizedRider3DBaseUrl("http://192.168.0.115:9000"))
        assertEquals("http://ugym-host.local:8000", normalizedRider3DBaseUrl("HTTP://UGYM-HOST.LOCAL"))
        assertNull(normalizedRider3DBaseUrl(""))
        assertNull(normalizedRider3DBaseUrl("   "))
        assertNull(normalizedRider3DBaseUrl("https://192.168.0.115:8000"))
        assertNull(normalizedRider3DBaseUrl("192.168.0.115:0"))
        assertNull(normalizedRider3DBaseUrl("192.168.0.115:70000"))
        assertNull(normalizedRider3DBaseUrl("192.168.0.115:abc"))
        assertNull(normalizedRider3DBaseUrl("192.168.0.115/api"))
        assertNull(normalizedRider3DBaseUrl("192.168.0.115:8000:1"))
        assertNull(normalizedRider3DBaseUrl(".192.168.0.115"))
    }

    @Test
    fun testIsRider3DActive() {
        assertTrue(isRider3DActive(isRider3DApp = true, isEnabled = true, hostInput = "192.168.0.115"))
        assertFalse(isRider3DActive(isRider3DApp = false, isEnabled = true, hostInput = "192.168.0.115"))
        assertFalse(isRider3DActive(isRider3DApp = true, isEnabled = false, hostInput = "192.168.0.115"))
        assertFalse(isRider3DActive(isRider3DApp = true, isEnabled = true, hostInput = ""))
    }

    @Test
    fun testRider3DStartAction() {
        assertEquals(Rider3DStartAction.PlainStart, rider3DStartAction(isRider3DApp = false, isEnabled = true, hostInput = ""))
        assertEquals(Rider3DStartAction.PlainStart, rider3DStartAction(isRider3DApp = true, isEnabled = false, hostInput = ""))
        assertEquals(Rider3DStartAction.NeedsHost, rider3DStartAction(isRider3DApp = true, isEnabled = true, hostInput = ""))
        assertEquals(Rider3DStartAction.NeedsHost, rider3DStartAction(isRider3DApp = true, isEnabled = true, hostInput = "not a host"))
        assertEquals(Rider3DStartAction.PickScene, rider3DStartAction(isRider3DApp = true, isEnabled = true, hostInput = "192.168.0.115:8000"))
    }

    @Test
    fun testIsRider3DHostStuck() {
        assertTrue(isRider3DHostStuck("waitUnity"))
        assertTrue(isRider3DHostStuck("prepare"))
        assertTrue(isRider3DHostStuck("start"))
        assertFalse(isRider3DHostStuck(""))
        assertFalse(isRider3DHostStuck("result"))
        assertFalse(isRider3DHostStuck("unknown"))
    }

    @Test
    fun testIsRider3DSceneReady() {
        assertFalse(isRider3DSceneReady(""))
        assertFalse(isRider3DSceneReady("waitUnity"))
        assertTrue(isRider3DSceneReady("prepare"))
        assertTrue(isRider3DSceneReady("start"))
        assertFalse(isRider3DSceneReady("result"))
    }

    @Test
    fun testRider3DEndClassSucceeded() {
        assertFalse(rider3DEndClassSucceeded(false, null))
        assertFalse(rider3DEndClassSucceeded(false, ""))
        assertFalse(rider3DEndClassSucceeded(true, "start"))
        assertFalse(rider3DEndClassSucceeded(true, "prepare"))
        assertFalse(rider3DEndClassSucceeded(true, "waitUnity"))
        assertTrue(rider3DEndClassSucceeded(true, ""))
        assertTrue(rider3DEndClassSucceeded(true, "result"))
        assertTrue(rider3DEndClassSucceeded(true, null))
    }

    @Test
    fun testRider3DStageUrlAndParseResponse() {
        assertEquals(
            "http://192.168.0.115:8000/api/v1/fitnessrider3d/GetUGymBikeStage",
            rider3DStageUrl("192.168.0.115")
        )
        assertNull(rider3DStageUrl(""))

        val idleJson = """{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"stage":"launcher","status":"","extra":null}}"""
        val idleResult = parseRider3DStageResponse(idleJson)
        assertTrue(idleResult.isSuccess)
        assertEquals(Rider3DStage(stage = "launcher", status = ""), idleResult.data)

        val prepareJson = """{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"stage":"launcher","status":"prepare","extra":null}}"""
        val prepareResult = parseRider3DStageResponse(prepareJson)
        assertTrue(prepareResult.isSuccess)
        assertEquals(Rider3DStage(stage = "launcher", status = "prepare"), prepareResult.data)

        val errJson = """{"ErrVer":1,"ErrPairs":[{"ErrCode":20,"ErrMsg":"General_ProcessFail"}],"Obj":null}"""
        val errResult = parseRider3DStageResponse(errJson)
        assertFalse(errResult.isSuccess)
        assertTrue(errResult.errorMessage!!.contains("20"))

        val badJson = parseRider3DStageResponse("not json")
        assertFalse(badJson.isSuccess)
    }

    @Test
    fun testRider3DStageDisplayText() {
        assertEquals("已連線（主機待命）", rider3DStageDisplayText("launcher", ""))
        assertEquals("已連線（正在啟動 3D 場景）", rider3DStageDisplayText("launcher", "waitUnity"))
        assertEquals("已連線（3D 場景準備完成）", rider3DStageDisplayText("launcher", "prepare"))
        assertEquals("已連線（3D 訓練進行中）", rider3DStageDisplayText("launcher", "start"))
        assertEquals("已連線（顯示訓練結果）", rider3DStageDisplayText("launcher", "result"))
    }

    @Test
    fun testRider3DPostureAndIntensityMapping() {
        assertEquals("0", rider3DPostureCode(PostureType.SEATED_FLAT))
        assertEquals("1", rider3DPostureCode(PostureType.SEATED_CLIMB))
        assertEquals("2", rider3DPostureCode(PostureType.STANDING_FLAT))
        assertEquals("3", rider3DPostureCode(PostureType.STANDING_CLIMB))
        assertEquals("0", rider3DPostureCode(PostureType.RECOVERY))
        assertEquals("0", rider3DPostureCode(PostureType.SPRINT))
        assertEquals("2", rider3DPostureCode(PostureType.JUMPS))

        assertEquals("55", rider3DIntensityPercent(1))
        assertEquals("65", rider3DIntensityPercent(2))
        assertEquals("75", rider3DIntensityPercent(3))
        assertEquals("85", rider3DIntensityPercent(4))
        assertEquals("90", rider3DIntensityPercent(5))
        assertEquals("65", rider3DIntensityPercent(99))

        assertEquals("85", rider3DTargetRpmString(85))
        assertEquals("1", rider3DTargetRpmString(0))
        assertEquals("250", rider3DTargetRpmString(300))
    }

    @Test
    fun testRider3DViewCommandJsonAndGate() {
        val on = org.json.JSONObject(buildRider3DUpdateWorkoutJson(command = "rpmview", rpmView = true))
        assertEquals("rpmview", on.getString("command"))
        assertEquals(true, on.get("rpmView"))
        assertTrue(on.get("rpmView") is Boolean)
        val off = org.json.JSONObject(buildRider3DUpdateWorkoutJson(command = "RpmView", rpmView = false))
        assertEquals(false, off.get("rpmView"))
        val lineup = org.json.JSONObject(buildRider3DUpdateWorkoutJson(command = "lineup"))
        assertEquals("lineup", lineup.getString("command"))
        assertEquals(1, lineup.length())

        assertTrue(canSendRider3DViewCommand(isActiveInHud = true, hasStartedOnHost = true, hasStoppedOnHost = false))
        assertFalse(canSendRider3DViewCommand(isActiveInHud = false, hasStartedOnHost = true, hasStoppedOnHost = false))
        assertFalse(canSendRider3DViewCommand(isActiveInHud = true, hasStartedOnHost = false, hasStoppedOnHost = false))
        assertFalse(canSendRider3DViewCommand(isActiveInHud = true, hasStartedOnHost = true, hasStoppedOnHost = true))
    }

    @Test
    fun testRider3DFocusCommandJson() {
        val rank = org.json.JSONObject(buildRider3DUpdateWorkoutJson(command = "focusRank", focusRank = 2))
        assertEquals("focusrank", rank.getString("command"))
        assertEquals("2", rank.get("focusRank"))
        assertTrue(rank.get("focusRank") is String)
        assertEquals(2, rank.length())
        val user = org.json.JSONObject(buildRider3DUpdateWorkoutJson(command = "focusUser", focusUserId = "0912345678"))
        assertEquals("focususer", user.getString("command"))
        assertEquals("0912345678", user.get("focusUserId"))
        assertTrue(user.get("focusUserId") is String)
        assertEquals(2, user.length())
        val url = rider3DUserTrainingInfosUrl("192.168.0.115")
        assertEquals("http://192.168.0.115:8000/api/v1/fitnessrider3d/GetUserTrainingInfos", url)
        assertNull(rider3DUserTrainingInfosUrl(""))
    }

    @Test
    fun testParseRider3DUserTrainingInfos() {
        val body = """{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"userTrainingInfos":[
            {"name":"小明","phone":"0911","imageUrl":"","status":"2","type":"x","rpm":80,"hr":120,"calorie":1.5,"sideForces":[],"rank":1,"deviceNo":"1"},
            {"name":"","phone":"0922","status":"2","rank":2,"deviceNo":3},
            {"phone":null}
        ],"currentSeconds":159}}"""
        val result = parseRider3DUserTrainingInfos(body)
        assertTrue(result.isSuccess)
        assertEquals(
            listOf(
                Rider3DRider(name = "小明", phone = "0911", deviceNo = "1"),
                Rider3DRider(name = "", phone = "0922", deviceNo = "3"),
                Rider3DRider(name = "", phone = "", deviceNo = "")
            ),
            result.data
        )

        val empty = parseRider3DUserTrainingInfos("""{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"userTrainingInfos":[],"currentSeconds":0}}""")
        assertTrue(empty.isSuccess)
        assertEquals(emptyList<Rider3DRider>(), empty.data)

        val noList = parseRider3DUserTrainingInfos("""{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{}}""")
        assertEquals(emptyList<Rider3DRider>(), noList.data)

        val failed = parseRider3DUserTrainingInfos("""{"ErrVer":1,"ErrPairs":[{"ErrCode":20,"ErrMsg":"x"}],"Obj":null}""")
        assertFalse(failed.isSuccess)
        assertEquals(20, failed.errorCode)

        assertFalse(parseRider3DUserTrainingInfos("not json").isSuccess)
    }

    @Test
    fun testRider3DFocusHelpers() {
        assertEquals(emptyList<Int>(), rider3DFocusRankOptions(0))
        assertEquals(emptyList<Int>(), rider3DFocusRankOptions(-1))
        assertEquals(listOf(1, 2, 3), rider3DFocusRankOptions(3))

        assertEquals(1, clampedRider3DFocusRank(0, 5))
        assertEquals(1, clampedRider3DFocusRank(-3, 5))
        assertEquals(4, clampedRider3DFocusRank(4, 5))
        assertEquals(5, clampedRider3DFocusRank(9, 5))
        assertEquals(1, clampedRider3DFocusRank(4, 0))

        fun rider(deviceNo: String) = Rider3DRider(name = "", phone = "p$deviceNo", deviceNo = deviceNo)
        val sorted = rider3DRidersSortedByDeviceNo(
            listOf(rider(""), rider("10"), rider("B"), rider("2"), rider(" 1 "), rider("A"), rider("2"))
        )
        assertEquals(listOf(" 1 ", "2", "2", "10", "A", "B", ""), sorted.map { it.deviceNo })
        assertEquals(emptyList<Rider3DRider>(), rider3DRidersSortedByDeviceNo(emptyList()))

        assertEquals("名次超過目前騎乘人數", rider3DFocusErrorMessage(0x09005))
        assertEquals("名次超過目前騎乘人數", rider3DFocusErrorMessage(36869))
        assertEquals("找不到這位學員", rider3DFocusErrorMessage(0x02000))
        assertEquals("找不到這位學員", rider3DFocusErrorMessage(8192))
        assertEquals("3D 連線異常", rider3DFocusErrorMessage(20))
        assertEquals("3D 連線異常", rider3DFocusErrorMessage(null))

        val rankErr = parseRider3DAckResponse("""{"ErrVer":1,"ErrPairs":[{"ErrCode":36869,"ErrMsg":null}],"Obj":null}""")
        assertFalse(rankErr.isSuccess)
        assertEquals(36869, rankErr.errorCode)
        assertEquals("名次超過目前騎乘人數", rider3DFocusErrorMessage(rankErr.errorCode))
        assertNull(parseRider3DAckResponse("""{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":null}""").errorCode)
    }

    @Test
    fun testSelectInitialRider3DSceneIdAndParseScenes() {
        val scenesJson = """{"ErrVer":1,"ErrPairs":[{"ErrCode":0,"ErrMsg":null}],"Obj":{"sceneInfos":[{"Id":"1","Name":"山林公路","Description":"森林"},{"Id":"2","Name":"海濱大道","Description":"海岸"}]}}"""
        val parsed = parseRider3DScenesResponse(scenesJson)
        assertTrue(parsed.isSuccess)
        val scenes = parsed.data!!
        assertEquals(2, scenes.size)
        assertEquals(Rider3DScene(id = "1", name = "山林公路", description = "森林"), scenes[0])
        assertEquals("2", selectInitialRider3DSceneId(scenes, "2"))
        assertEquals("1", selectInitialRider3DSceneId(scenes, "99"))
        assertEquals("1", selectInitialRider3DSceneId(emptyList(), ""))
    }

    @Test
    fun testBuildRider3DEnterTrainingAndUpdateWorkoutJson() {
        val enterJson = org.json.JSONObject(buildRider3DEnterTrainingJson("c1", "極限燃脂", 300_000, ""))
        assertEquals("c1", enterJson.getString("classId"))
        assertEquals("極限燃脂", enterJson.getString("classTitle"))
        assertEquals("300000", enterJson.getString("classDuration"))
        assertEquals("1", enterJson.getString("sceneId"))

        val enterUrl = rider3DEnterTrainingUrl("192.168.0.115", "c1", "Test", 60_000, "2")
        assertTrue(enterUrl!!.startsWith("http://192.168.0.115:8000/api/v1/fitnessrider3d/EnterTraining?json="))

        val startJson = org.json.JSONObject(buildRider3DUpdateWorkoutJson(command = "start", trap = false, groupRide = true))
        assertEquals("start", startJson.getString("command"))
        assertEquals(false, startJson.getBoolean("trap"))
        assertEquals(true, startJson.getBoolean("groupRide"))

        val updateJson = org.json.JSONObject(
            buildRider3DUpdateWorkoutJson(
                command = "update",
                targetRpm = 110,
                intensityZone = 4,
                posture = PostureType.SPRINT
            )
        )
        assertEquals("update", updateJson.getString("command"))
        assertEquals("110", updateJson.getString("rpm"))
        assertEquals("85", updateJson.getString("intensity"))
        assertEquals("0", updateJson.getString("posture"))
    }

    @Test
    fun testRider3DStepCommandsAndExitCommand() {
        val cue1 = Rider3DCueSnapshot(segmentIndex = 0, cueId = "cue1", targetRpm = 85, intensityZone = 2, posture = PostureType.SEATED_FLAT)
        val cue2 = Rider3DCueSnapshot(segmentIndex = 0, cueId = "cue2", targetRpm = 65, intensityZone = 4, posture = PostureType.STANDING_CLIMB)

        val (waitState, waitCmds) = rider3DStepCommands(
            state = Rider3DSyncState(),
            hostStatus = "waitUnity",
            isPlaying = true,
            totalSegments = 2,
            currentSegmentIndex = 0,
            currentOffsetSeconds = 1.0,
            currentDurationSeconds = 180.0,
            snapshot = cue1
        )
        assertTrue(waitCmds.isEmpty())
        assertFalse(waitState.hasStartedOnHost)

        val (startedState, startCmds) = rider3DStepCommands(
            state = waitState,
            hostStatus = "prepare",
            isPlaying = true,
            totalSegments = 2,
            currentSegmentIndex = 0,
            currentOffsetSeconds = 2.0,
            currentDurationSeconds = 180.0,
            snapshot = cue1
        )
        assertTrue(startedState.hasStartedOnHost)
        assertEquals(
            listOf(
                Rider3DCommandSpec(command = "start"),
                Rider3DCommandSpec(command = "update", targetRpm = 85, intensityZone = 2, posture = PostureType.SEATED_FLAT)
            ),
            startCmds
        )

        val (sameCueState, sameCmds) = rider3DStepCommands(
            state = startedState,
            hostStatus = "start",
            isPlaying = true,
            totalSegments = 2,
            currentSegmentIndex = 0,
            currentOffsetSeconds = 5.0,
            currentDurationSeconds = 180.0,
            snapshot = cue1
        )
        assertTrue(sameCmds.isEmpty())

        val (nextCueState, nextCueCmds) = rider3DStepCommands(
            state = sameCueState,
            hostStatus = "start",
            isPlaying = true,
            totalSegments = 2,
            currentSegmentIndex = 0,
            currentOffsetSeconds = 30.0,
            currentDurationSeconds = 180.0,
            snapshot = cue2
        )
        assertEquals(
            listOf(Rider3DCommandSpec(command = "update", targetRpm = 65, intensityZone = 4, posture = PostureType.STANDING_CLIMB)),
            nextCueCmds
        )

        val (pausedState, pauseCmds) = rider3DStepCommands(
            state = nextCueState,
            hostStatus = "start",
            isPlaying = false,
            totalSegments = 2,
            currentSegmentIndex = 0,
            currentOffsetSeconds = 40.0,
            currentDurationSeconds = 180.0,
            snapshot = cue2
        )
        assertEquals(listOf(Rider3DCommandSpec(command = "pause")), pauseCmds)
        assertEquals("exit", rider3DCommandOnHudExit(pausedState.hasStoppedOnHost))

        val nearEndState = pausedState.copy(lastIsPlaying = true, lastOffsetSeconds = 179.5)
        val (stoppedState, stopCmds) = rider3DStepCommands(
            state = nearEndState,
            hostStatus = "start",
            isPlaying = false,
            totalSegments = 2,
            currentSegmentIndex = 1,
            currentOffsetSeconds = 0.0,
            currentDurationSeconds = 180.0,
            snapshot = cue2
        )
        assertTrue(stoppedState.hasStoppedOnHost)
        assertEquals(listOf(Rider3DCommandSpec(command = "stop")), stopCmds)
        assertNull(rider3DCommandOnHudExit(stoppedState.hasStoppedOnHost))
    }

    @Test
    fun testIntensityBarHeightFraction() {
        assertEquals(0.2f, com.fitnessrider.ui.components.intensityBarHeightFraction(1), 0.0001f)
        assertEquals(0.6f, com.fitnessrider.ui.components.intensityBarHeightFraction(3), 0.0001f)
        assertEquals(1.0f, com.fitnessrider.ui.components.intensityBarHeightFraction(5), 0.0001f)
        assertEquals(0.2f, com.fitnessrider.ui.components.intensityBarHeightFraction(0), 0.0001f)
        assertEquals(1.0f, com.fitnessrider.ui.components.intensityBarHeightFraction(9), 0.0001f)
    }

    @Test
    fun testPlaybackStallNeedsThreeSecondsOfFrozenPosition() {
        assertFalse(isPlaybackStalled(0))
        assertFalse(isPlaybackStalled(29))
        assertTrue(isPlaybackStalled(30))
    }

    @Test
    fun testSoundEffectLibraryCompletenessAndHelpers() {
        assertEquals(19, SoundEffectLibrary.presets.size)
        val ids = SoundEffectLibrary.presets.map { it.id }.toSet()
        assertEquals(19, ids.size)
        assertTrue("cheer" in ids)
        assertTrue("applause" in ids)
        assertTrue("stadium_cheer" in ids)
        assertTrue("small_applause" in ids)
        assertTrue("fanfare" in ids)
        assertTrue("level_up" in ids)
        assertTrue("success_chime" in ids)
        assertTrue("countdown_beep" in ids)
        assertTrue("countdown5" in ids)
        assertTrue("heartbeat" in ids)
        assertTrue("whistle" in ids)
        assertTrue("airhorn" in ids)
        assertTrue("boing" in ids)
        assertTrue("fail_trombone" in ids)
        assertTrue(SoundEffectLibrary.presets.all { it.scenarioHint.isNotBlank() })

        assertTrue(SoundEffectLibrary.presets(SoundEffectCategory.MOTIVATION).isNotEmpty())
        assertTrue(SoundEffectLibrary.presets(SoundEffectCategory.COUNTDOWN).isNotEmpty())
        assertTrue(SoundEffectLibrary.presets(SoundEffectCategory.FUN).isNotEmpty())

        assertTrue(SoundEffectLibrary.isSupportedAudioFileName("horn.mp3"))
        assertTrue(SoundEffectLibrary.isSupportedAudioFileName("bell.WAV"))
        assertFalse(SoundEffectLibrary.isSupportedAudioFileName("notes.txt"))

        val presetEffect = WorkoutSoundEffect(id = "e1", segmentId = "s1", offsetMs = 5000, effectId = "countdown5")
        assertEquals("語音倒數五秒", soundEffectDisplayTitle(presetEffect))
        assertEquals("⏱️", soundEffectEmoji("countdown5"))
        assertEquals("起跑倒數嗶聲", soundEffectDisplayTitle(WorkoutSoundEffect(effectId = "countdown_beep")))
        assertEquals("🚦", soundEffectEmoji("countdown_beep"))
        assertEquals("🔊", soundEffectEmoji("custom"))

        val customEffect = buildCustomWorkoutSoundEffect("s1", 9000, "coach_laugh.m4a")
        assertEquals(SoundEffectLibrary.CUSTOM_EFFECT_ID, customEffect.effectId)
        assertEquals("coach_laugh", soundEffectDisplayTitle(customEffect))
        assertEquals("coach_laugh.m4a", customEffect.customFileName)

        assertEquals(
            listOf("a.mp3", "b.wav", "Z.m4a"),
            customSoundEffectFileNames(listOf("Z.m4a", "ignore.txt", "b.wav", "a.mp3", "readme.md"))
        )

        assertEquals(0, clampedSoundEffectOffsetMs(-500, 120_000))
        assertEquals(120_000, clampedSoundEffectOffsetMs(150_000, 120_000))
        assertEquals(45_000, clampedSoundEffectOffsetMs(45_000, 120_000))
    }

    @Test
    fun testTriggeredSoundEffectsAndSorting() {
        val e0 = WorkoutSoundEffect(id = "e0", offsetMs = 0, effectId = "whistle")
        val e1 = WorkoutSoundEffect(id = "e1", offsetMs = 15_000, effectId = "cheer")
        val e2 = WorkoutSoundEffect(id = "e2", offsetMs = 45_000, effectId = "countdown5")
        val ordered = sortedSoundEffects(listOf(e2, e0, e1))
        assertEquals(listOf("e0", "e1", "e2"), ordered.map { it.id })

        val atStart = triggeredSoundEffects(ordered, previousOffsetMs = -1, currentOffsetMs = 100, triggeredIds = emptySet())
        assertEquals(listOf("e0"), atStart.map { it.id })

        val alreadyTriggered = triggeredSoundEffects(ordered, previousOffsetMs = 14_900, currentOffsetMs = 15_100, triggeredIds = setOf("e1"))
        assertTrue(alreadyTriggered.isEmpty())

        val crossed = triggeredSoundEffects(ordered, previousOffsetMs = 14_900, currentOffsetMs = 15_100, triggeredIds = setOf("e0"))
        assertEquals(listOf("e1"), crossed.map { it.id })

        val seekForwardJump = triggeredSoundEffects(ordered, previousOffsetMs = 1000, currentOffsetMs = 50_000, triggeredIds = emptySet())
        assertTrue(seekForwardJump.isEmpty())

        val seekBackward = triggeredSoundEffects(ordered, previousOffsetMs = 20_000, currentOffsetMs = 15_000, triggeredIds = emptySet())
        assertTrue(seekBackward.isEmpty())
    }

    @Test
    fun testSoundEffectsArchiveSerializationAndLegacyCompatibility() {
        val testClass = WorkoutClass(
            id = "sfx-class-1",
            title = "音效測試課表",
            segments = listOf(
                WorkoutSegment(
                    id = "sfx-seg-1",
                    classId = "sfx-class-1",
                    title = "衝刺歡呼段",
                    musicFileName = "sprint.mp3",
                    durationMs = 180_000,
                    cues = listOf(
                        WorkoutCue(id = "c1", segmentId = "sfx-seg-1", offsetMs = 10_000)
                    ),
                    soundEffects = listOf(
                        WorkoutSoundEffect(
                            id = "s1",
                            segmentId = "sfx-seg-1",
                            offsetMs = 30_000,
                            effectId = "cheer",
                            title = "全場歡呼"
                        ),
                        WorkoutSoundEffect(
                            id = "s2",
                            segmentId = "sfx-seg-1",
                            offsetMs = 120_000,
                            effectId = SoundEffectLibrary.CUSTOM_EFFECT_ID,
                            title = "教練彩蛋",
                            customFileName = "joke.wav"
                        )
                    )
                )
            )
        )

        val json = RiderClassArchiveService.serializeClassToJson(testClass)
        val decoded = RiderClassArchiveService.deserializeJsonToClass(json)
        assertEquals(2, decoded.segments[0].soundEffects.size)
        assertEquals("cheer", decoded.segments[0].soundEffects[0].effectId)
        assertEquals(30_000, decoded.segments[0].soundEffects[0].offsetMs)
        assertEquals("joke.wav", decoded.segments[0].soundEffects[1].customFileName)

        val regenerated = RiderClassArchiveService.regenerateIds(decoded)
        assertNotEquals("s1", regenerated.segments[0].soundEffects[0].id)
        assertEquals(regenerated.segments[0].id, regenerated.segments[0].soundEffects[0].segmentId)
        assertEquals("joke.wav", regenerated.segments[0].soundEffects[1].customFileName)

        val legacyJson = """
            {
              "id": "legacy-1",
              "title": "舊版無音效課表",
              "author": "Coach",
              "createdAt": 1700000000.0,
              "totalDurationMs": 60000,
              "estimatedCalories": 50.0,
              "segments": [
                {
                  "id": "seg-1",
                  "classId": "legacy-1",
                  "orderIndex": 0,
                  "title": "暖身",
                  "musicFileName": "warm.mp3",
                  "durationMs": 60000,
                  "baseBpm": 120.0,
                  "playbackRate": 1.0,
                  "intensityZone": 2,
                  "cues": []
                }
              ]
            }
        """.trimIndent()
        val legacyDecoded = RiderClassArchiveService.deserializeJsonToClass(legacyJson)
        assertTrue(legacyDecoded.segments[0].soundEffects.isEmpty())
    }

    @Test
    fun testDuplicatedClassTitle() {
        fun title(source: String, vararg existing: String) =
            RiderClassArchiveService.duplicatedClassTitle(source, existing.toList())
        assertEquals("週一班（複製）", title("週一班", "週一班"))
        assertEquals("週一班（複製 2）", title("週一班", "週一班", "週一班（複製）"))
        assertEquals("週一班（複製 3）", title("週一班（複製）", "週一班（複製）", "週一班（複製 2）"))
        assertEquals("週一班（複製）", title("週一班（複製 2）", "週一班（複製 2）"))
    }

    @Test
    fun testDuplicatedClassKeepsContentWithNewIds() {
        val cue = WorkoutCue(id = "cue", segmentId = "seg", offsetMs = 5_000, targetRpm = 90)
        val effect = WorkoutSoundEffect(id = "sfx", segmentId = "seg", offsetMs = 8_000)
        val segment = WorkoutSegment(
            id = "seg", classId = "class", orderIndex = 0, title = "爬坡", musicFileName = "climb.mp3",
            durationMs = 200_000, playbackRate = 0.96, cues = listOf(cue), soundEffects = listOf(effect)
        )
        val source = WorkoutClass(
            id = "class", title = "週一班", createdAt = "2026-01-01T00:00:00Z", segments = listOf(segment),
            streamingPlaylistUrl = "https://open.spotify.com/playlist/abc"
        )

        val copy = RiderClassArchiveService.duplicatedClass(source, listOf("週一班"))
        val copiedSegment = copy.segments.single()

        assertNotEquals(source.id, copy.id)
        assertNotEquals(segment.id, copiedSegment.id)
        assertNotEquals(cue.id, copiedSegment.cues.single().id)
        assertNotEquals(effect.id, copiedSegment.soundEffects.single().id)
        assertEquals("", copy.createdAt)
        assertEquals("週一班（複製）", copy.title)
        assertEquals(source.streamingPlaylistUrl, copy.streamingPlaylistUrl)
        assertEquals(
            segment.copy(
                id = copiedSegment.id,
                classId = copy.id,
                cues = listOf(cue.copy(id = copiedSegment.cues.single().id, segmentId = copiedSegment.id)),
                soundEffects = listOf(effect.copy(id = copiedSegment.soundEffects.single().id, segmentId = copiedSegment.id))
            ),
            copiedSegment
        )
    }
}
