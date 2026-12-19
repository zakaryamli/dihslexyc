package com.brahmadeo.supertonic.tts.playback

import com.brahmadeo.supertonic.tts.data.MonthlyStatsEntity
import com.brahmadeo.supertonic.tts.data.SettingsRepository
import com.brahmadeo.supertonic.tts.data.StatsDao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.time.YearMonth

/**
 * Counts only seconds where audio is actually coming out (the player reports `isPlaying`), so
 * pauses and synthesis stalls are excluded. Stats are keyed by `YearMonth`, so a new month
 * starts at 0:00 automatically even if the app was not opened on the 1st; older months stay in
 * the table as history.
 */
class ListeningTracker(
    private val dao: StatsDao,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope
) {
    private var pendingMs = 0L

    /** Re-evaluated every 30 s so the widget rolls over at midnight on the 1st while open. */
    val currentMonth: Flow<YearMonth> = flow {
        while (true) {
            emit(YearMonth.now())
            delay(30_000)
        }
    }.distinctUntilChanged()

    val currentStats: Flow<MonthlyStatsEntity?> = currentMonth.flatMapLatest { dao.observe(it.toString()) }

    @Synchronized
    fun addPlayed(ms: Long) {
        if (ms <= 0 || ms > 5_000) return // ignore clock jumps
        pendingMs += ms
        if (pendingMs >= 5_000) flush()
    }

    @Synchronized
    fun flush() {
        val seconds = pendingMs / 1000
        if (seconds <= 0) return
        pendingMs -= seconds * 1000
        val month = YearMonth.now().toString()
        val goal = settings.current.monthlyGoalMinutes * 60L
        scope.launch(Dispatchers.IO) { dao.addSeconds(month, seconds, goal) }
    }

    fun resetCurrentMonth() {
        synchronized(this) { pendingMs = 0 }
        scope.launch(Dispatchers.IO) { dao.reset(YearMonth.now().toString(), System.currentTimeMillis()) }
    }

    fun setGoalMinutes(minutes: Int) {
        settings.setMonthlyGoalMinutes(minutes)
        scope.launch(Dispatchers.IO) {
            val month = YearMonth.now().toString()
            dao.insertIfMissing(MonthlyStatsEntity(month, 0, minutes * 60L))
            dao.setGoal(month, minutes * 60L)
        }
    }
}
