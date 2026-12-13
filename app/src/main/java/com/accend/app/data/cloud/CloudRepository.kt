package com.accend.app.data.cloud

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.room.withTransaction
import com.accend.app.data.db.AccendDatabase
import com.accend.app.data.db.DeepWorkLogEntity
import com.accend.app.data.db.ExerciseEntity
import com.accend.app.data.db.ExerciseLogEntity
import com.accend.app.data.db.ExerciseProgressionEntity
import com.accend.app.data.db.MeditationLogEntity
import com.accend.app.data.db.MoneyTransactionEntity
import com.accend.app.data.db.MuscleGroup
import com.accend.app.data.db.NutritionLogEntity
import com.accend.app.data.db.ReadingLogEntity
import com.accend.app.data.db.ScreenTimeLogEntity
import com.accend.app.data.db.TargetUnit
import com.accend.app.data.export.exerciseToJson
import com.accend.app.data.prefs.PrefsRepository
import com.accend.app.data.repo.SeedRepository
import com.accend.app.util.AccendDate
import com.accend.app.util.ImageUtils
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** EXP thresholds used across the app, the leaderboard and the Home HUD. */
object LevelCalculator {
    const val EXP_PER_LEVEL = 500L
    const val INITIAL_EXP = 100L

    fun level(exp: Long): Int = (exp / EXP_PER_LEVEL).toInt() + 1
    fun progress(exp: Long): Float = (exp % EXP_PER_LEVEL).toFloat() / EXP_PER_LEVEL.toFloat()
    fun nextLevelAt(exp: Long): Long = (level(exp).toLong() * EXP_PER_LEVEL)
}

data class LeaderboardEntry(
    val uid: String = "",
    val name: String = "",
    val photoB64: String? = null,
    val photoUrl: String? = null,
    val exp: Long = 0,
    val rank: Int = 0
)

/** Profile stored in Firestore — the authoritative identity, independent of Firebase Auth. */
data class RemoteProfile(
    val name: String,
    val photoB64: String?,
    val photoUrl: String?,
    val joinedDate: String?,
    val exists: Boolean
)

/**
 * Single gateway to Firebase Auth, Firestore and FCM.
 *
 * Firestore layout:
 *   users/{uid}                     -> name, displayName, photoB64, photoUrl, exp, fcmToken, joinedDate
 *   users/{uid}/logs/{yyyy-MM-dd}   -> exercise / nutrition / mind / money snapshots
 */
class CloudRepository(
    private val context: Context,
    private val db: AccendDatabase,
    private val seedRepo: SeedRepository,
    private val prefsRepo: PrefsRepository
) {

    companion object {
        private const val TAG = "CloudRepository"
        private const val PENDING_EXP_PREFS = "accend_pending_exp"
        private const val PENDING_EXP_PREFIX = "pending:"
    }

    private val pendingExpPrefs: SharedPreferences
        get() = context.getSharedPreferences(PENDING_EXP_PREFS, Context.MODE_PRIVATE)

    private val auth = FirebaseAuth.getInstance()
    private val firestore = FirebaseFirestore.getInstance()

    val isSignedIn: Boolean get() = auth.currentUser != null
    val currentUid: String? get() = auth.currentUser?.uid
    val currentUser: FirebaseUser? get() = auth.currentUser

    private val users get() = firestore.collection("users")
    private fun logDoc(uid: String, date: String) =
        users.document(uid).collection("logs").document(date)
    private fun planDoc(uid: String) =
        users.document(uid).collection("plan").document("current")

    fun authState(): Flow<FirebaseUser?> = callbackFlow {
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser) }
        auth.addAuthStateListener(listener)
        trySend(auth.currentUser)
        awaitClose { auth.removeAuthStateListener(listener) }
    }

    /** Waits for Firebase Auth to finish restoring a persisted session after a cold start. */
    suspend fun awaitAuthUser(): FirebaseUser? = try {
        withTimeout(4_000L) { authState().filterNotNull().first() }
    } catch (_: TimeoutCancellationException) {
        null
    }

    /**
     * Returns the stored Firestore profile for returning users, or null only when the read
     * succeeds and the document genuinely does not exist. Firestore/network failures are thrown
     * so the UI keeps the user on the sign-in screen instead of assuming they are new.
     */
    suspend fun signInWithGoogle(idToken: String): RemoteProfile? {
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential).await()
        // Auth is fully settled after await(); use the listener to confirm the session.
        val user = awaitAuthUser() ?: auth.currentUser ?: return null
        val snapshot = users.document(user.uid).get().await()
        val existed = snapshot.exists()
        runCatching { ensureUserDocument(snapshot) }
        fullSync()
        return if (existed) profileFrom(snapshot.data, user.displayName) else null
    }

    suspend fun fetchRemoteProfile(): RemoteProfile? {
        val user = awaitAuthUser() ?: auth.currentUser ?: return null
        val snapshot = users.document(user.uid).get().await()
        if (!snapshot.exists()) return null
        return profileFrom(snapshot.data, user.displayName)
    }

    private fun profileFrom(raw: Map<String, Any>?, authName: String?): RemoteProfile {
        fun field(key: String): String? = (raw?.get(key) as? String)?.takeIf { it.isNotBlank() }
        return RemoteProfile(
            name = field("name") ?: field("displayName") ?: authName ?: "Operator",
            photoB64 = field("photoB64"),
            photoUrl = field("photoUrl"),
            joinedDate = field("joinedDate"),
            exists = true
        )
    }

    suspend fun signOut() {
        auth.signOut()
        pendingExpPrefs.edit().clear().apply()
    }

    /** Creates the user document on first login and keeps profile/token fresh afterwards. */
    suspend fun ensureUserDocument(knownSnapshot: DocumentSnapshot? = null) {
        val user = auth.currentUser ?: return
        val ref = users.document(user.uid)
        val token = runCatching { FirebaseMessaging.getInstance().token.await() }.getOrNull()
        val snapshot = knownSnapshot ?: runCatching { ref.get().await() }.getOrNull()

        if (snapshot == null || !snapshot.exists()) {
            // Brand-new user: seed from Auth once. Afterwards Firestore is authoritative —
            // never overwrite a custom in-app name/photo with the Auth profile on re-login.
            val authName = user.displayName?.takeIf { it.isNotBlank() } ?: "Operator"
            val data = HashMap<String, Any>()
            data["uid"] = user.uid
            data["name"] = authName
            data["displayName"] = authName
            data["photoUrl"] = user.photoUrl?.toString() ?: ""
            data["exp"] = LevelCalculator.INITIAL_EXP
            data["fcmToken"] = token ?: ""
            data["joinedDate"] = AccendDate.today().toIsoString()
            data["updatedAt"] = FieldValue.serverTimestamp()
            ref.set(data).await()
        } else {
            val update = HashMap<String, Any>()
            if (!token.isNullOrBlank()) update["fcmToken"] = token
            update["updatedAt"] = FieldValue.serverTimestamp()
            runCatching { ref.update(update).await() }
        }
    }

    suspend fun refreshFcmToken(token: String) {
        val uid = currentUid ?: return
        runCatching {
            users.document(uid).update("fcmToken", token).await()
        }
    }

    /** Publishes the in-app profile so the leaderboard uses it instead of the Auth profile. */
    suspend fun updateProfile(name: String, localPhotoUri: String?, removePhoto: Boolean) {
        val uid = currentUid ?: return
        val cleanName = name.trim().ifBlank { "Operator" }
        val update = HashMap<String, Any>()
        update["name"] = cleanName
        update["displayName"] = cleanName
        if (removePhoto) {
            update["photoB64"] = ""
            update["photoUrl"] = ""
        } else if (!localPhotoUri.isNullOrBlank()) {
            update["photoB64"] = ImageUtils.encodeProfileThumbBase64(localPhotoUri) ?: ""
            // Clear the Auth photo so it can never be used as a leaderboard fallback.
            update["photoUrl"] = ""
        }
        update["updatedAt"] = FieldValue.serverTimestamp()
        runCatching {
            users.document(uid).set(update, SetOptions.merge()).await()
        }.onFailure { error -> Log.e(TAG, "Failed to publish profile for $uid", error) }
    }

    /** Removes the account, all log subcollections and the Auth user. */
    suspend fun deleteAccount(idToken: String?) {
        val user = auth.currentUser ?: return
        if (!idToken.isNullOrBlank()) {
            user.reauthenticate(GoogleAuthProvider.getCredential(idToken, null)).await()
        }
        val uid = user.uid
        runCatching { planDoc(uid).delete().await() }
        listOf("logs", "exp_events").forEach { name ->
            while (true) {
                val docs = users.document(uid).collection(name).limit(400).get().await().documents
                if (docs.isEmpty()) break
                val batch = firestore.batch()
                docs.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
        }
        users.document(uid).delete().await()
        user.delete().await()
        pendingExpPrefs.edit().clear().apply()
    }

    /**
     * Idempotent EXP grant: the event document key is deterministic for repeatable tasks, so
     * re-ticking a restored checkbox after reinstall cannot award EXP twice. Failed grants are
     * queued locally and retried by [flushPendingExp].
     */
    suspend fun awardExp(amount: Int, eventKey: String): Boolean {
        val awarded = awardExpOnce(amount, eventKey)
        if (awarded) flushPendingExp()
        return awarded
    }

    /** Retries queued EXP grants; deterministic event keys make every retry safe. */
    suspend fun flushPendingExp() {
        if (currentUid == null) return
        val pending = pendingExpPrefs.all
            .filterKeys { it.startsWith(PENDING_EXP_PREFIX) }
            .mapNotNull { (key, value) ->
                (value as? Int)?.let { key.removePrefix(PENDING_EXP_PREFIX) to it }
            }
        for ((eventKey, amount) in pending) {
            if (awardExpOnce(amount, eventKey)) {
                pendingExpPrefs.edit().remove(PENDING_EXP_PREFIX + eventKey).apply()
            }
        }
    }

    private suspend fun awardExpOnce(amount: Int, eventKey: String): Boolean {
        val uid = currentUid ?: return true
        if (amount <= 0 || eventKey.isBlank()) return true
        return try {
            firestore.runTransaction { tx ->
                val eventRef = users.document(uid).collection("exp_events").document(eventKey)
                if (tx.get(eventRef).exists()) return@runTransaction true
                val ref = users.document(uid)
                val snap = tx.get(ref)
                val current = (snap.get("exp") as? Number)?.toLong() ?: LevelCalculator.INITIAL_EXP
                tx.set(
                    eventRef,
                    mapOf("amount" to amount, "createdAt" to FieldValue.serverTimestamp())
                )
                tx.update(
                    ref,
                    mapOf("exp" to current + amount, "updatedAt" to FieldValue.serverTimestamp())
                )
                true
            }.await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: FirebaseFirestoreException) {
            if (error.code == FirebaseFirestoreException.Code.ALREADY_EXISTS) {
                Log.d(TAG, "EXP event already exists: $eventKey")
                true
            } else {
                Log.e(TAG, "Failed to award EXP for $eventKey (code=${error.code})", error)
                pendingExpPrefs.edit().putInt(PENDING_EXP_PREFIX + eventKey, amount).apply()
                false
            }
        } catch (error: Exception) {
            Log.e(TAG, "Failed to award EXP for $eventKey", error)
            pendingExpPrefs.edit().putInt(PENDING_EXP_PREFIX + eventKey, amount).apply()
            false
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun observeMyExp(): Flow<Long> = authState().flatMapLatest { user ->
        if (user == null) {
            flowOf(0L)
        } else {
            callbackFlow {
                val registration = users.document(user.uid).addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.e(TAG, "Could not read EXP", error)
                    }
                    val raw = snapshot?.get("exp") ?: snapshot?.get("totalExp")
                    trySend((raw as? Number)?.toLong() ?: LevelCalculator.INITIAL_EXP)
                }
                awaitClose { registration.remove() }
            }
        }
    }

    fun observeLeaderboard(): Flow<List<LeaderboardEntry>> = callbackFlow {
        fun mapEntry(doc: DocumentSnapshot, index: Int): LeaderboardEntry {
            fun field(key: String) = doc.getString(key)?.takeIf { it.isNotBlank() }
            val rawExp = doc.get("exp") ?: doc.get("totalExp")
            return LeaderboardEntry(
                uid = doc.id,
                name = field("name") ?: field("displayName") ?: "OPERATOR",
                photoB64 = field("photoB64"),
                photoUrl = field("photoUrl"),
                exp = (rawExp as? Number)?.toLong() ?: 0L,
                rank = index + 1
            )
        }

        var registration: ListenerRegistration? = null

        // Some projects have docs without an `exp` field (orderBy skips those) or lack the
        // composite/index permissions. Keep the ordered query, but fall back to an unordered
        // read sorted on the client when it returns nothing or errors.
        fun startUnorderedFallback() {
            registration?.remove()
            Log.w(TAG, "Ordered leaderboard query unavailable; using unordered fallback")
            registration = users.limit(50).addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e(TAG, "Leaderboard fallback query failed", error)
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val entries = snapshot?.documents.orEmpty()
                    .mapIndexed { index, doc -> mapEntry(doc, index) }
                    .sortedByDescending { it.exp }
                    .take(50)
                    .mapIndexed { index, entry -> entry.copy(rank = index + 1) }
                trySend(entries)
            }
        }

        registration = users
            .orderBy("exp", Query.Direction.DESCENDING)
            .limit(50)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    Log.e(TAG, "Leaderboard ordered query failed", error)
                    startUnorderedFallback()
                    return@addSnapshotListener
                }
                if (snapshot == null || snapshot.isEmpty) {
                    startUnorderedFallback()
                    return@addSnapshotListener
                }
                trySend(snapshot.documents.mapIndexed { index, doc -> mapEntry(doc, index) })
            }
        awaitClose { registration?.remove() }
    }

    private enum class PlanRestoreResult { RESTORED, MISSING, ERROR }

    /**
     * Publishes ALL exercises (including archived) with their ladder JSON as one document at
     * users/{uid}/plan/current. Called after every plan edit. Shape reuses the export JSON.
     */
    suspend fun savePlanToCloud() {
        val uid = currentUid ?: return
        withTimeoutOrNull(15_000L) {
            runCatching {
                val levelsByExercise = db.exerciseDao().allProgressionsOnce()
                    .associateBy { it.exerciseId }
                val rows = db.exerciseDao().allOnce().map { e ->
                    jsonToFirestoreMap(exerciseToJson(e, levelsByExercise[e.id]?.levelsList))
                }
                planDoc(uid).set(
                    mapOf<String, Any>(
                        "exercises" to rows,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }.onFailure { Log.e(TAG, "Plan save failed", it) }
        }
    }

    /**
     * Restores the cloud plan on a fresh install (planSeeded == false) BEFORE defaults are
     * seeded and BEFORE logs are pulled, so pulled log names map to the restored rows.
     * Refuses to overwrite when local exercise logs already exist (upgraded install with a
     * purely local plan): the local plan then stays authoritative and publishes on next edit.
     */
    private suspend fun restorePlanFromCloud(uid: String): PlanRestoreResult {
        if (db.exerciseLogDao().allOnce().isNotEmpty()) return PlanRestoreResult.ERROR
        return try {
            val snapshot = planDoc(uid).get().await()
            if (!snapshot.exists()) return PlanRestoreResult.MISSING
            @Suppress("UNCHECKED_CAST")
            val rawExercises = snapshot.get("exercises") as? List<*> ?: return PlanRestoreResult.MISSING
            if (rawExercises.isEmpty()) return PlanRestoreResult.MISSING
            val parsed = rawExercises.mapNotNull { item ->
                (item as? Map<*, *>)?.let { row ->
                    exerciseFromFirestoreMap(row) to (row["levelsList"] as? String)
                }
            }
            if (parsed.isEmpty()) return PlanRestoreResult.MISSING
            db.withTransaction {
                db.exerciseDao().deleteAll()
                parsed.forEach { (exercise, levelsList) ->
                    val newId = db.exerciseDao().insertRaw(exercise)
                    if (!levelsList.isNullOrBlank()) {
                        db.exerciseDao().upsertProgression(
                            ExerciseProgressionEntity(newId, levelsList)
                        )
                    }
                }
            }
            prefsRepo.setPlanSeeded(true)
            PlanRestoreResult.RESTORED
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.e(TAG, "Plan restore failed", error)
            PlanRestoreResult.ERROR
        }
    }

    /** Pull remote logs down first, then push the merged local state back up. */
    suspend fun fullSync() {
        val uid = currentUid ?: return
        // Plan first (fresh installs): restore the cloud plan before seeding defaults and
        // before pulling logs, since remote exercise logs are keyed by exercise name.
        if (!prefsRepo.getSnapshot().planSeeded) {
            when (restorePlanFromCloud(uid)) {
                PlanRestoreResult.RESTORED -> Unit
                PlanRestoreResult.MISSING -> {
                    seedRepo.seedIfEmpty()
                    // Brand-new cloud account: publish the seeded default plan once.
                    savePlanToCloud()
                }
                PlanRestoreResult.ERROR -> seedRepo.seedIfEmpty()
            }
        } else {
            seedRepo.seedIfEmpty()
        }
        // Log sync is best-effort: a missing logs permission must not block sign-in.
        runCatching { pullAll(uid) }.onFailure { Log.e(TAG, "Log pull failed", it) }
        val today = AccendDate.today()
        val todayIso = today.toIsoString()
        runCatching { pushDay(uid, todayIso) }.onFailure { Log.e(TAG, "Log push failed", it) }
        // Also publish the last 30 days so a fresh install can recover history immediately.
        for (i in 1 until 30) {
            runCatching { pushDay(uid, today.minusDays(i).toIsoString()) }
                .onFailure { Log.e(TAG, "History push failed for day -$i", it) }
        }
    }

    suspend fun pushDayIfSignedIn(date: String) {
        val uid = currentUid ?: return
        withTimeoutOrNull(10_000L) {
            runCatching { pushDay(uid, date) }
        }
    }

    /** Converts the shared export JSON object into a Firestore-safe map (drops JSON nulls). */
    private fun jsonToFirestoreMap(obj: JSONObject): Map<String, Any> {
        val map = HashMap<String, Any>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            when (val value = obj.get(key)) {
                JSONObject.NULL -> Unit
                is JSONObject -> map[key] = jsonToFirestoreMap(value)
                is JSONArray -> map[key] = (0 until value.length()).mapNotNull { i ->
                    when (val item = value.get(i)) {
                        JSONObject.NULL -> null
                        is JSONObject -> jsonToFirestoreMap(item)
                        else -> item
                    }
                }
                else -> map[key] = value
            }
        }
        return map
    }

    /** Inverse of [exerciseToJson] for Firestore rows; missing v2 fields use defaults. */
    private fun exerciseFromFirestoreMap(row: Map<*, *>): ExerciseEntity {
        fun string(key: String): String? = (row[key] as? String)?.takeIf { it.isNotBlank() }
        fun int(key: String, default: Int): Int = (row[key] as? Number)?.toInt() ?: default
        return ExerciseEntity(
            name = string("name") ?: "Exercise",
            muscleGroup = runCatching { MuscleGroup.valueOf(string("muscleGroup") ?: "") }
                .getOrDefault(MuscleGroup.RECOVERY),
            currentLevelIndex = int("currentLevelIndex", 0),
            sets = int("sets", 1),
            targetReps = int("targetReps", 0),
            unit = runCatching { TargetUnit.valueOf(string("unit") ?: "") }
                .getOrDefault(TargetUnit.REPS),
            orderInDay = int("orderInDay", 1),
            dayOfWeek = int("dayOfWeek", 1),
            levelSince = string("levelSince"),
            suggestionSnoozedOn = string("suggestionSnoozedOn"),
            expReward = int("expReward", 0),
            createdOn = string("createdOn") ?: "2000-01-01",
            archivedOn = string("archivedOn"),
            isCustom = row["isCustom"] as? Boolean ?: false
        )
    }

    private suspend fun pushDay(uid: String, date: String) {
        val data = HashMap<String, Any>()

        val exercises = ArrayList<Map<String, Any>>()
        db.exerciseLogDao().forDateOnce(date).forEach { log ->
            val row = HashMap<String, Any>()
            val exercise = db.exerciseDao().getById(log.exerciseId)
            row["exerciseId"] = log.exerciseId
            row["exerciseName"] = exercise?.name ?: log.levelNameSnapshot
            row["dayOfWeek"] = exercise?.dayOfWeek ?: 0
            row["done"] = log.done
            row["levelName"] = log.levelNameSnapshot
            row["volume"] = log.volumeSnapshot
            exercises.add(row)
        }
        data["exercise"] = exercises

        val nutrition = HashMap<String, Any>()
        db.nutritionDao().forDateOnce(date)?.let { n ->
            nutrition["protein"] = n.protein
            nutrition["heavyMeals"] = n.heavyMeals
            nutrition["breakfast"] = n.breakfast
            nutrition["hydration"] = n.hydration
            nutrition["sleep9h"] = n.sleep9h
        }
        data["nutrition"] = nutrition

        val mind = HashMap<String, Any>()
        val meditations = ArrayList<Map<String, Any>>()
        db.mindDao().meditationForDateOnce(date).forEach { m ->
            val row = HashMap<String, Any>()
            row["minutes"] = m.minutes
            row["restlessness"] = m.restlessness
            meditations.add(row)
        }
        val deepWork = ArrayList<Map<String, Any>>()
        db.mindDao().deepWorkForDateOnce(date).forEach { d ->
            val row = HashMap<String, Any>()
            row["minutes"] = d.minutes
            row["completed"] = d.completed
            deepWork.add(row)
        }
        mind["meditations"] = meditations
        mind["deepWork"] = deepWork
        db.mindDao().screenTimeForDateOnce(date)?.let { mind["screenTime"] = it.minutes }
        db.mindDao().readingForDateOnce(date)?.let { mind["reading"] = it.pages }
        data["mind"] = mind

        val money = HashMap<String, Any>()
        val transactions = ArrayList<Map<String, Any>>()
        db.moneyDao().allOnce().filter { it.date == date }.forEach { t ->
            val row = HashMap<String, Any>()
            row["type"] = t.type
            row["amount"] = t.amount
            row["category"] = t.category ?: ""
            row["source"] = t.source ?: ""
            row["note"] = t.note ?: ""
            row["impulseAnswer"] = t.impulseAnswer ?: ""
            transactions.add(row)
        }
        val savings = ArrayList<Map<String, Any>>()
        db.savingsDao().allOnce().filter { it.date == date }.forEach { s ->
            val row = HashMap<String, Any>()
            row["amount"] = s.amount
            row["direction"] = s.direction
            savings.add(row)
        }
        val skills = ArrayList<Map<String, Any>>()
        db.skillDao().allOnce().filter { it.date == date }.forEach { s ->
            val row = HashMap<String, Any>()
            row["hours"] = s.hours
            row["tag"] = s.tag
            skills.add(row)
        }
        money["transactions"] = transactions
        money["savings"] = savings
        money["skills"] = skills
        data["money"] = money
        data["updatedAt"] = FieldValue.serverTimestamp()

        // Never overwrite a remote day with an empty local snapshot (fresh reinstall).
        val mindMap = mind as Map<*, *>
        val moneyMap = money as Map<*, *>
        val hasLocalData = exercises.isNotEmpty() || nutrition.isNotEmpty() ||
            (mindMap["meditations"] as? List<*>)?.isNotEmpty() == true ||
            (mindMap["deepWork"] as? List<*>)?.isNotEmpty() == true ||
            mindMap["screenTime"] != null || mindMap["reading"] != null ||
            (moneyMap["transactions"] as? List<*>)?.isNotEmpty() == true ||
            (moneyMap["savings"] as? List<*>)?.isNotEmpty() == true ||
            (moneyMap["skills"] as? List<*>)?.isNotEmpty() == true
        if (!hasLocalData) return

        logDoc(uid, date).set(data).await()
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun pullAll(uid: String) {
        val snapshot = runCatching {
            users.document(uid).collection("logs").get().await()
        }.getOrNull() ?: return

        val localExercises = db.exerciseDao().allOnce()
        for (doc in snapshot.documents) {
            val date = doc.id
            if (date.isBlank()) continue
            runCatching { pullDay(date, doc.data, localExercises) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun pullDay(date: String, raw: Map<String, Any>?, localExercises: List<com.accend.app.data.db.ExerciseEntity>) {
        if (raw == null) return

        val logDate = AccendDate.parseOrNull(date)
        val logDow = logDate?.weekdaySundayOne
        (raw["exercise"] as? List<*>)?.forEach { item ->
            val row = item as? Map<*, *> ?: return@forEach
            val name = (row["exerciseName"] as? String) ?: (row["levelName"] as? String) ?: return@forEach
            // Prefer name + weekday of the log's date (custom plans reuse names across days),
            // then fall back to name-only for legacy logs.
            val exercise = localExercises.firstOrNull {
                it.name == name && logDow != null && it.dayOfWeek == logDow && it.isActiveOn(date)
            } ?: localExercises.firstOrNull { it.name == name } ?: return@forEach
            val done = row["done"] as? Boolean ?: false
            val volume = (row["volume"] as? Number)?.toDouble() ?: 0.0
            db.exerciseLogDao().upsert(
                ExerciseLogEntity(
                    date = date,
                    exerciseId = exercise.id,
                    done = done,
                    levelNameSnapshot = (row["levelName"] as? String) ?: name,
                    volumeSnapshot = volume
                )
            )
        }

        (raw["nutrition"] as? Map<*, *>)?.let { n ->
            if (n.isNotEmpty() && db.nutritionDao().forDateOnce(date) == null) {
                db.nutritionDao().upsert(
                    NutritionLogEntity(
                        date = date,
                        protein = n["protein"] as? Boolean ?: false,
                        heavyMeals = n["heavyMeals"] as? Boolean ?: false,
                        breakfast = n["breakfast"] as? Boolean ?: false,
                        hydration = n["hydration"] as? Boolean ?: false,
                        sleep9h = n["sleep9h"] as? Boolean ?: false
                    )
                )
            }
        }

        (raw["mind"] as? Map<*, *>)?.let { mind ->
            val meds = mind["meditations"] as? List<*> ?: emptyList<Any>()
            if (db.mindDao().meditationForDateOnce(date).isEmpty()) {
                meds.forEach { item ->
                    val row = item as? Map<*, *> ?: return@forEach
                    db.mindDao().insertMeditation(
                        MeditationLogEntity(
                            date = date,
                            minutes = (row["minutes"] as? Number)?.toInt() ?: 1,
                            restlessness = (row["restlessness"] as? String) ?: "still"
                        )
                    )
                }
            }
            val deeps = mind["deepWork"] as? List<*> ?: emptyList<Any>()
            if (db.mindDao().deepWorkForDateOnce(date).isEmpty()) {
                deeps.forEach { item ->
                    val row = item as? Map<*, *> ?: return@forEach
                    db.mindDao().insertDeepWork(
                        DeepWorkLogEntity(
                            date = date,
                            minutes = (row["minutes"] as? Number)?.toInt() ?: 1,
                            completed = row["completed"] as? Boolean ?: false
                        )
                    )
                }
            }
            (mind["screenTime"] as? Number)?.let { minutes ->
                if (db.mindDao().screenTimeForDateOnce(date) == null) {
                    db.mindDao().upsertScreenTime(ScreenTimeLogEntity(date = date, minutes = minutes.toInt()))
                }
            }
            (mind["reading"] as? Number)?.let { pages ->
                if (db.mindDao().readingForDateOnce(date) == null) {
                    db.mindDao().upsertReading(ReadingLogEntity(date = date, pages = pages.toInt()))
                }
            }
        }

        (raw["money"] as? Map<*, *>)?.let { money ->
            val txs = money["transactions"] as? List<*> ?: emptyList<Any>()
            if (db.moneyDao().allOnce().none { it.date == date }) {
                txs.forEach { item ->
                    val row = item as? Map<*, *> ?: return@forEach
                    db.moneyDao().insert(
                        MoneyTransactionEntity(
                            date = date,
                            type = (row["type"] as? String) ?: "IN",
                            amount = (row["amount"] as? Number)?.toLong() ?: 0L,
                            category = row["category"] as? String,
                            source = row["source"] as? String,
                            note = row["note"] as? String,
                            impulseAnswer = row["impulseAnswer"] as? String
                        )
                    )
                }
            }
        }
    }
}
