package com.fitnessrider.data

import android.content.Context
import com.fitnessrider.model.*
import com.fitnessrider.ui.editor.resolveUniqueMusicFileName
import org.json.JSONArray
import org.json.JSONObject
import java.io.*
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class RiderClassArchiveService(private val context: Context) {
    private val repository = ClassRepository(context)
    private val musicDir = repository.musicDirectory
    private val soundEffectsDir = repository.soundEffectsDirectory

    fun exportRiderClass(workoutClass: WorkoutClass): File? {
        return try {
            val exportDir = File(context.cacheDir, "exports")
            if (!exportDir.exists()) exportDir.mkdirs()

            val sanitizedTitle = workoutClass.title.replace(Regex("[^a-zA-Z0-9_\\u4e00-\\u9fa5]"), "_")
            val zipFile = File(exportDir, "$sanitizedTitle.riderclass")

            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile))).use { zos ->
                val jsonBytes = serializeClassToJson(workoutClass).toByteArray(Charsets.UTF_8)
                writeStoredEntry(zos, "workout_class.json", jsonBytes)

                for (fileName in workoutClass.segments.map { it.musicFileName }.filter { it.isNotBlank() }.distinct()) {
                    val audioFile = File(musicDir, fileName)
                    if (audioFile.exists()) {
                        writeStoredEntry(zos, fileName, audioFile)
                    }
                }

                val customSfxNames = workoutClass.segments
                    .flatMap { it.soundEffects }
                    .map { it.customFileName }
                    .filter { it.isNotBlank() }
                    .distinct()
                for (sfxFileName in customSfxNames) {
                    val sfxFile = File(soundEffectsDir, sfxFileName)
                    if (sfxFile.exists()) {
                        writeStoredEntry(zos, "sfx/$sfxFileName", sfxFile)
                    }
                }
            }
            zipFile
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    suspend fun importRiderClass(zipFile: File): WorkoutClass? {
        val importTempDir = File(context.cacheDir, "import_${UUID.randomUUID()}")
        return try {
            importTempDir.mkdirs()
            var jsonString: String? = null
            val extractedAudio = mutableMapOf<String, File>()
            val extractedSfx = mutableMapOf<String, File>()

            ZipInputStream(BufferedInputStream(FileInputStream(zipFile))).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                var index = 0
                while (entry != null) {
                    if (entry.name == "workout_class.json") {
                        val buffer = ByteArrayOutputStream()
                        zis.copyTo(buffer)
                        jsonString = buffer.toString(Charsets.UTF_8.name())
                    } else if (!entry.isDirectory) {
                        val tempFile = File(importTempDir, "entry_$index")
                        FileOutputStream(tempFile).use { fos ->
                            zis.copyTo(fos)
                        }
                        if (entry.name.startsWith("sfx/")) {
                            extractedSfx[entry.name.removePrefix("sfx/")] = tempFile
                        } else {
                            extractedAudio[entry.name] = tempFile
                        }
                        index++
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val jsonStr = jsonString ?: return null
            val nameMapping = resolveImportedFileNames(extractedAudio, musicDir)
            val sfxMapping = resolveImportedFileNames(extractedSfx, soundEffectsDir)
            var workoutClass = regenerateIds(deserializeJsonToClass(jsonStr))
            workoutClass = workoutClass.copy(
                segments = workoutClass.segments.map { seg ->
                    val resolvedMusic = nameMapping[seg.musicFileName] ?: seg.musicFileName
                    val updatedEffects = seg.soundEffects.map { effect ->
                        val resolvedSfx = sfxMapping[effect.customFileName]
                        if (resolvedSfx != null && resolvedSfx != effect.customFileName) {
                            effect.copy(customFileName = resolvedSfx)
                        } else {
                            effect
                        }
                    }
                    seg.copy(musicFileName = resolvedMusic, soundEffects = updatedEffects)
                }
            )

            repository.saveClass(workoutClass)
            workoutClass
        } catch (e: Exception) {
            e.printStackTrace()
            null
        } finally {
            importTempDir.deleteRecursively()
        }
    }

    companion object {
        internal fun writeStoredEntry(zos: ZipOutputStream, name: String, bytes: ByteArray) {
            val crc = CRC32()
            crc.update(bytes)
            val entry = ZipEntry(name)
            entry.method = ZipEntry.STORED
            entry.size = bytes.size.toLong()
            entry.compressedSize = bytes.size.toLong()
            entry.crc = crc.value
            zos.putNextEntry(entry)
            zos.write(bytes)
            zos.closeEntry()
        }

        private fun writeStoredEntry(zos: ZipOutputStream, name: String, file: File) {
            val crc = CRC32()
            var size = 0L
            FileInputStream(file).use { fis ->
                val buffer = ByteArray(8192)
                var read = fis.read(buffer)
                while (read >= 0) {
                    crc.update(buffer, 0, read)
                    size += read
                    read = fis.read(buffer)
                }
            }
            val entry = ZipEntry(name)
            entry.method = ZipEntry.STORED
            entry.size = size
            entry.compressedSize = size
            entry.crc = crc.value
            zos.putNextEntry(entry)
            FileInputStream(file).use { fis -> fis.copyTo(zos) }
            zos.closeEntry()
        }

        internal fun duplicatedClassTitle(title: String, existingTitles: Collection<String>): String {
            val baseTitle = title.replace(Regex("（複製( \\d+)?）$"), "")
            val firstCopy = "$baseTitle（複製）"
            if (firstCopy !in existingTitles) return firstCopy
            return generateSequence(2) { it + 1 }
                .map { "$baseTitle（複製 $it）" }
                .first { it !in existingTitles }
        }

        fun duplicatedClass(source: WorkoutClass, existingTitles: Collection<String>): WorkoutClass =
            regenerateIds(source).copy(
                title = duplicatedClassTitle(source.title, existingTitles),
                createdAt = ""
            )

        internal fun regenerateIds(wc: WorkoutClass): WorkoutClass {
            val newClassId = UUID.randomUUID().toString()
            val newSegments = wc.segments.map { seg ->
                val newSegmentId = UUID.randomUUID().toString()
                seg.copy(
                    id = newSegmentId,
                    classId = newClassId,
                    cues = seg.cues.map { cue ->
                        cue.copy(id = UUID.randomUUID().toString(), segmentId = newSegmentId)
                    },
                    soundEffects = seg.soundEffects.map { effect ->
                        effect.copy(id = UUID.randomUUID().toString(), segmentId = newSegmentId)
                    }
                )
            }
            return wc.copy(id = newClassId, segments = newSegments)
        }

        internal fun resolveImportedFileNames(extracted: Map<String, File>, musicDir: File): Map<String, String> {
            if (!musicDir.exists()) musicDir.mkdirs()
            val existingNames = musicDir.list()?.toMutableSet() ?: mutableSetOf()
            val mapping = mutableMapOf<String, String>()
            val canonicalDir = musicDir.canonicalPath

            for ((entryName, tempFile) in extracted) {
                val requestedDest = File(musicDir, entryName)
                if (!requestedDest.canonicalPath.startsWith(canonicalDir + File.separator)) {
                    tempFile.delete()
                    continue
                }

                val finalName = when {
                    !requestedDest.exists() -> entryName
                    filesAreIdentical(requestedDest, tempFile) -> entryName
                    else -> resolveUniqueMusicFileName(entryName, existingNames)
                }

                val finalDest = File(musicDir, finalName)
                if (!finalDest.exists()) {
                    tempFile.copyTo(finalDest)
                }
                tempFile.delete()

                existingNames.add(finalName)
                mapping[entryName] = finalName
            }

            return mapping
        }

        private fun filesAreIdentical(a: File, b: File): Boolean {
            if (a.length() != b.length()) return false
            FileInputStream(a).use { sa ->
                FileInputStream(b).use { sb ->
                    val bufA = ByteArray(8192)
                    val bufB = ByteArray(8192)
                    while (true) {
                        val readA = sa.read(bufA)
                        val readB = sb.read(bufB)
                        if (readA != readB) return false
                        if (readA == -1) return true
                        if (!bufA.copyOfRange(0, readA).contentEquals(bufB.copyOfRange(0, readB))) return false
                    }
                }
            }
        }

        fun serializeClassToJson(wc: WorkoutClass): String {
            val root = JSONObject()
            root.put("id", wc.id)
            root.put("title", wc.title)
            root.put("author", wc.author)
            root.put("createdAt", wc.createdAt)
            root.put("totalDurationMs", wc.totalDurationMs)
            root.put("estimatedCalories", wc.estimatedCalories)
            root.put("streamingPlaylistUrl", wc.streamingPlaylistUrl)

            val segArray = JSONArray()
            for (seg in wc.segments) {
                val segObj = JSONObject()
                segObj.put("id", seg.id)
                segObj.put("classId", seg.classId)
                segObj.put("orderIndex", seg.orderIndex)
                segObj.put("title", seg.title)
                segObj.put("musicFileName", seg.musicFileName)
                segObj.put("durationMs", seg.durationMs)
                segObj.put("baseBpm", seg.baseBpm)
                segObj.put("playbackRate", seg.playbackRate)
                segObj.put("intensityZone", seg.intensityZone)

                val cueArray = JSONArray()
                for (cue in seg.cues) {
                    val cueObj = JSONObject()
                    cueObj.put("id", cue.id)
                    cueObj.put("segmentId", cue.segmentId)
                    cueObj.put("offsetMs", cue.offsetMs)
                    cueObj.put("posture", cue.posture.rawValue)
                    cueObj.put("targetRpm", cue.targetRpm)
                    cueObj.put("resistanceLevel", cue.resistanceLevel)
                    cueObj.put("message", cue.message)
                    cueObj.put("handPosition", cue.handPosition.value)
                    cueObj.put("reminders", JSONArray(cue.reminders))
                    cueArray.put(cueObj)
                }
                segObj.put("cues", cueArray)

                val sfxArray = JSONArray()
                for (effect in seg.soundEffects) {
                    val sfxObj = JSONObject()
                    sfxObj.put("id", effect.id)
                    sfxObj.put("segmentId", effect.segmentId)
                    sfxObj.put("offsetMs", effect.offsetMs)
                    sfxObj.put("effectId", effect.effectId)
                    sfxObj.put("title", effect.title)
                    sfxObj.put("customFileName", effect.customFileName)
                    sfxArray.put(sfxObj)
                }
                segObj.put("soundEffects", sfxArray)
                segArray.put(segObj)
            }
            root.put("segments", segArray)
            return root.toString(2)
        }

        fun deserializeJsonToClass(jsonStr: String): WorkoutClass {
            val root = JSONObject(jsonStr)
            val id = root.optString("id")
            val title = root.optString("title")
            val author = root.optString("author")
            val createdAt = root.optString("createdAt")
            val totalDurationMs = root.optInt("totalDurationMs")
            val estimatedCalories = root.optDouble("estimatedCalories")
            val streamingPlaylistUrl = normalizedStreamingPlaylistUrl(root.optString("streamingPlaylistUrl")) ?: ""

            val segArray = root.optJSONArray("segments") ?: JSONArray()
            val segments = mutableListOf<WorkoutSegment>()

            for (i in 0 until segArray.length()) {
                val sObj = segArray.getJSONObject(i)
                val cues = mutableListOf<WorkoutCue>()
                val cArray = sObj.optJSONArray("cues") ?: JSONArray()
                for (j in 0 until cArray.length()) {
                    val cObj = cArray.getJSONObject(j)
                    val posture = PostureType.fromRaw(cObj.optString("posture"))
                    val handPos = if (cObj.has("handPosition")) {
                        HandPosition.fromValue(cObj.optInt("handPosition"))
                    } else {
                        posture.defaultHandPosition
                    }
                    val remList = mutableListOf<String>()
                    val rArray = cObj.optJSONArray("reminders")
                    if (rArray != null) {
                        for (k in 0 until rArray.length()) {
                            remList.add(rArray.getString(k))
                        }
                    }
                    cues.add(
                        WorkoutCue(
                            id = cObj.optString("id"),
                            segmentId = cObj.optString("segmentId"),
                            offsetMs = cObj.optInt("offsetMs"),
                            posture = posture,
                            targetRpm = cObj.optInt("targetRpm"),
                            resistanceLevel = cObj.optString("resistanceLevel"),
                            message = cObj.optString("message"),
                            handPosition = handPos,
                            reminders = remList
                        )
                    )
                }

                val soundEffects = mutableListOf<WorkoutSoundEffect>()
                val sfxArray = sObj.optJSONArray("soundEffects")
                if (sfxArray != null) {
                    for (j in 0 until sfxArray.length()) {
                        val sfxObj = sfxArray.getJSONObject(j)
                        soundEffects.add(
                            WorkoutSoundEffect(
                                id = sfxObj.optString("id").ifBlank { UUID.randomUUID().toString() },
                                segmentId = sfxObj.optString("segmentId"),
                                offsetMs = sfxObj.optInt("offsetMs"),
                                effectId = sfxObj.optString("effectId").ifBlank { SoundEffectLibrary.DEFAULT_EFFECT_ID },
                                title = sfxObj.optString("title"),
                                customFileName = sfxObj.optString("customFileName")
                            )
                        )
                    }
                }

                segments.add(
                    WorkoutSegment(
                        id = sObj.optString("id"),
                        classId = sObj.optString("classId"),
                        orderIndex = sObj.optInt("orderIndex"),
                        title = sObj.optString("title"),
                        musicFileName = sObj.optString("musicFileName"),
                        durationMs = sObj.optInt("durationMs"),
                        baseBpm = sObj.optDouble("baseBpm"),
                        playbackRate = sObj.optDouble("playbackRate", 1.0),
                        intensityZone = sObj.optInt("intensityZone", 2),
                        cues = cues,
                        soundEffects = soundEffects
                    )
                )
            }

            return WorkoutClass(
                id = id,
                title = title,
                author = author,
                createdAt = createdAt,
                totalDurationMs = totalDurationMs,
                estimatedCalories = estimatedCalories,
                segments = segments,
                streamingPlaylistUrl = streamingPlaylistUrl
            )
        }
    }
}
