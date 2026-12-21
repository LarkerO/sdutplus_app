package cn.bg7qvu.sdutplus.study

import android.content.Context
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Shared by the foreground importer, periodic reader and notification receiver. */
internal object LearningStore {
    private const val KIND = "learning-v1"
    val revision = MutableStateFlow(0L)
    private val sessions get() = UserManager.getInstance().sessionState

    fun load(c: Context, owner: AcademicDataScope): Map<LearningSite, LearningData> =
        LearningSite.entries.associateWith { site ->
            runCatching { read(c, owner, site) }.getOrDefault(LearningData())
        }

    fun read(c: Context, owner: AcademicDataScope, site: LearningSite): LearningData {
        val snapshot = AcademicSnapshotStore.from(c, sessions).read(owner, KIND, site.name)
        return snapshot?.let { LearningData.read(site, it.data) } ?: LearningData()
    }

    fun update(c: Context, owner: AcademicDataScope, token: SessionToken, site: LearningSite,
               change: ((LearningData) -> LearningData?)?): LearningData? = synchronized(sessions) {
        if (!sessions.isCurrent(token)) return null
        val old = if (change == null) null else read(c, owner, site)
        val next = if (change == null) LearningData() else change(requireNotNull(old)) ?: return null
        if (!AcademicSnapshotStore.from(c, sessions).save(owner, KIND, site.name, next.json(), token)) return null
        if (change == null) LearningProfiles.retire(c, owner.account, site)
        if (old?.synced != next.synced) LearningSync.clearStatus(c, owner.account, site)
        revision.update { it + 1 }
        LearningDeadlines.refresh(c)
        next
    }
}
