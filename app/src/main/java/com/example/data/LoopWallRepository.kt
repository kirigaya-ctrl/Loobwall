package com.example.data

import android.content.Context
import com.example.R
import com.example.firebase.OperationType
import com.example.firebase.handleFirestoreError
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class LoopWallRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("Please sign in with Google to sync LoopWall presets.")

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(fsErr ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun ensureUserProfile(userId: String, displayName: String): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val docRef = db.collection("users").document(uid)
            val snap = docRef.get().await()
            if (!snap.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to displayName.trim().take(100),
                    "preferredPowerMode" to PowerMode.BALANCED.name,
                    "autoPauseOnBatterySaver" to true,
                    "defaultMuted" to true,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePowerPreferences(
        userId: String,
        powerMode: PowerMode,
        autoPauseOnBatterySaver: Boolean,
        defaultMuted: Boolean
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val docRef = db.collection("users").document(uid)
            docRef.update(
                mapOf(
                    "preferredPowerMode" to powerMode.name,
                    "autoPauseOnBatterySaver" to autoPauseOnBatterySaver,
                    "defaultMuted" to defaultMuted,
                    "updatedAt" to FieldValue.serverTimestamp()
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    fun observePresets(userId: String): Flow<List<WallpaperPreset>> = flow {
        val path = "users/$userId/presets"
        emitAll(
            db.collection("users").document(userId).collection("presets")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        WallpaperPreset::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.updatedAt?.seconds ?: it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun savePreset(userId: String, preset: WallpaperPreset): Result<String> {
        val basePath = "users/$userId/presets"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val docRef = db.collection("users").document(uid).collection("presets").document()
            val safeName = preset.name.trim().ifBlank { "Loop Preset" }.take(80)
            val safeStart = preset.trimStartMs.coerceIn(0L, 3_600_000L)
            val safeEnd = preset.trimEndMs.coerceIn(safeStart, 3_600_000L)
            val safeDuration = maxOf(preset.durationMs, safeEnd).coerceIn(0L, 3_600_000L)
            val safeFps = preset.fpsCap.let { if (it in listOf(15L, 24L, 30L, 60L)) it else 24L }

            val payload = linkedMapOf<String, Any?>(
                "name" to safeName,
                "sourceLabel" to preset.sourceLabel.trim().take(120),
                "videoUri" to preset.videoUri?.take(1024)?.takeIf { it.isNotBlank() },
                "sourceType" to WallpaperSourceType.fromRaw(preset.sourceType).name,
                "trimStartMs" to safeStart,
                "trimEndMs" to safeEnd,
                "durationMs" to safeDuration,
                "loopEnabled" to preset.loopEnabled,
                "playbackSpeed" to preset.playbackSpeed.coerceIn(0.25, 2.0),
                "muted" to preset.muted,
                "scaleMode" to ScaleMode.fromRaw(preset.scaleMode).name,
                "pauseOnBatterySaver" to preset.pauseOnBatterySaver,
                "fpsCap" to safeFps,
                "storageMode" to StorageMode.fromRaw(preset.storageMode).name,
                "estimatedSizeKb" to preset.estimatedSizeKb.coerceIn(0L, 5_000_000L),
                "aiMood" to preset.aiMood?.take(60)?.takeIf { it.isNotBlank() },
                "aiPaletteHex" to preset.aiPaletteHex?.take(64)?.takeIf { it.isNotBlank() },
                "activeFlag" to preset.activeFlag,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }.mapValues { it.value!! }

            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, basePath)
            Result.failure(e)
        }
    }

    suspend fun markPresetActive(userId: String, activePresetId: String, allPresetIds: List<String>): Result<Unit> {
        val path = "users/$userId/presets/$activePresetId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val batch = db.batch()
            val col = db.collection("users").document(uid).collection("presets")
            allPresetIds.forEach { id ->
                batch.update(
                    col.document(id),
                    mapOf(
                        "activeFlag" to (id == activePresetId),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
            }
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun deletePreset(userId: String, presetId: String): Result<Unit> {
        val path = "users/$userId/presets/$presetId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            require(presetId.isNotBlank())
            db.collection("users").document(uid).collection("presets").document(presetId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeAiCreations(userId: String): Flow<List<AiCreationLog>> = flow {
        val path = "users/$userId/aiCreations"
        emitAll(
            db.collection("users").document(userId).collection("aiCreations")
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        AiCreationLog::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val fsErr = findFirestoreError(error)
                    if (fsErr == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == userId) {
                        handleFirestoreError(fsErr ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun logAiCreation(userId: String, log: AiCreationLog): Result<String> {
        val basePath = "users/$userId/aiCreations"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            val docRef = db.collection("users").document(uid).collection("aiCreations").document()
            val payload = linkedMapOf<String, Any?>(
                "title" to log.title.trim().ifBlank { "AI Creation" }.take(100),
                "mode" to AiMode.fromRaw(log.mode).name,
                "prompt" to log.prompt.trim().ifBlank { "Prompt" }.take(1000),
                "aspectRatio" to log.aspectRatio?.take(16)?.takeIf { it.isNotBlank() },
                "imageSize" to log.imageSize?.take(8)?.takeIf { it.isNotBlank() },
                "summary" to log.summary.trim().take(2000),
                "recommendedLoopStartMs" to log.recommendedLoopStartMs?.coerceIn(0L, 3_600_000L),
                "recommendedLoopEndMs" to log.recommendedLoopEndMs?.coerceIn(0L, 3_600_000L),
                "paletteHex" to log.paletteHex?.take(64)?.takeIf { it.isNotBlank() },
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }.mapValues { it.value!! }

            docRef.set(payload).await()
            Result.success(docRef.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, basePath)
            Result.failure(e)
        }
    }

    suspend fun deleteAiCreation(userId: String, creationId: String): Result<Unit> {
        val path = "users/$userId/aiCreations/$creationId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user mismatch" }
            require(creationId.isNotBlank())
            db.collection("users").document(uid).collection("aiCreations").document(creationId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    private fun findFirestoreError(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()
}
