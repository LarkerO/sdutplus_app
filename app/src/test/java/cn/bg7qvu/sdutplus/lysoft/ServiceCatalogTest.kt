package cn.bg7qvu.sdutplus.lysoft

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceCatalogTest {
    private fun app(id: String, name: String) = LightAppItem(id, name, "2", "https://example.test", "")

    @Test
    fun generatedSectionsBecomeUsefulCategoriesAndDuplicateAppsAppearOnce() {
        val timetable = app("course", "课程表")
        val library = app("library", "我的借阅")
        val groups = listOf(
            LightAppGroup("1", "应用分组 2", listOf(timetable, library)),
            LightAppGroup("2", "应用分组 3", listOf(timetable))
        )
        val result = serviceSections(groups, "")
        assertEquals(listOf("学习教务", "图书资源"), result.map { it.groupName })
        assertEquals(2, result.sumOf { it.apps.size })
    }

    @Test
    fun searchTrimsWhitespaceAndPreservesNamedServerCategories() {
        val groups = listOf(LightAppGroup("1", "图书馆服务", listOf(app("library", "我的借阅"), app("notice", "通知公告"))))
        val results = serviceSections(groups, "  借阅  ")
        assertEquals("图书馆服务", results.single().groupName)
        assertEquals("library", results.single().apps.single().yyid)
        assertTrue(serviceSections(groups, "不存在的服务").isEmpty())
    }

    @Test
    fun initialFavoritesOnlyReferenceAvailableCampusServices() {
        val groups = listOf(LightAppGroup("1", "应用分组 1", listOf(app("course", "课程表"), app("library", "我的借阅"), app("notice", "通知公告"))))
        assertEquals(setOf("course", "library"), defaultFavoriteIds(groups))
        assertTrue(defaultFavoriteIds(emptyList()).isEmpty())
    }

    @Test
    fun emptyResponsesAndEmptySectionsKeepUsableCachedApps() {
        val cached = listOf(LightAppGroup("home", "首页应用", listOf(app("course", "课程表"))))
        assertEquals(cached, selectAvailableServiceGroups(emptyList(), cached))
        assertEquals(cached, selectAvailableServiceGroups(listOf(LightAppGroup("empty", "空分组", emptyList())), cached))
        val updated = listOf(LightAppGroup("home", "首页应用", listOf(app("library", "我的借阅"))))
        assertEquals(updated, selectAvailableServiceGroups(updated, cached))
    }

    @Test
    fun campusLifeAndAcademicServicesLeadAndCardAndTimetableAreDefaultFavorites() {
        val groups = listOf(
            LightAppGroup(
                "all", "应用分组 2",
                listOf(app("notice", "通知公告"), app("library", "我的借阅"), app("course", "课表"), app("card", "一卡通"))
            )
        )
        assertEquals(listOf("校园生活", "学习教务", "图书资源", "综合服务"), serviceSections(groups, "").map { it.groupName })
        assertTrue(defaultFavoriteIds(groups).containsAll(listOf("card", "course")))
        assertEquals(
            listOf("card", "course", "library"),
            CampusUiState(groups = groups, favoriteIds = defaultFavoriteIds(groups)).favorites.map { it.yyid }
        )
    }
}
