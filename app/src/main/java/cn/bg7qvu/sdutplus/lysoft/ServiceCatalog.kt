package cn.bg7qvu.sdutplus.lysoft

/** An empty directory response must not discard a usable cached directory. */
fun selectAvailableServiceGroups(primary: List<LightAppGroup>, fallback: List<LightAppGroup>): List<LightAppGroup> =
    if (primary.any { it.apps.isNotEmpty() }) primary else fallback

fun serviceCategory(app: LightAppItem): String = when {
    listOf("课", "成绩", "考试", "教学", "选修", "学分").any { app.name.contains(it) } -> "学习教务"
    listOf("借阅", "图书", "馆藏").any { app.name.contains(it) } -> "图书资源"
    listOf("卡", "宿舍", "电", "餐", "报修", "请假", "社团", "校车", "场地").any { app.name.contains(it) } -> "校园生活"
    else -> "综合服务"
}

/** Preserve named sections; replace machine-generated names with useful categories. */
fun serviceSections(groups: List<LightAppGroup>, query: String): List<LightAppGroup> {
    val seen = mutableSetOf<String>()
    val sections = linkedMapOf<String, MutableList<LightAppItem>>()
    for (group in groups) for (app in group.apps) {
        if (!seen.add(app.yyid) || !app.name.contains(query.trim(), ignoreCase = true)) continue
        val title = group.groupName.takeUnless {
            it.isBlank() || it.startsWith("应用分组") || it in setOf("轻应用", "首页应用", "全部应用")
        } ?: serviceCategory(app)
        sections.getOrPut(title) { mutableListOf() }.add(app)
    }
    return sections.map { (name, apps) -> LightAppGroup(name, name, apps.sortedBy(::servicePriority)) }
        .sortedBy { section ->
            when {
                section.groupName.contains("生活") -> 0
                listOf("学习", "教务", "教学").any { section.groupName.contains(it) } -> 1
                section.groupName.contains("图书") -> 2
                else -> 3
            }
        }
}

fun servicePriority(app: LightAppItem): Int = when {
    app.name.contains("一卡通") || app.name.contains("校园卡") -> 0
    app.name.contains("课表") || app.name.contains("课程表") -> 1
    else -> 2
}

fun defaultFavoriteIds(groups: List<LightAppGroup>): Set<String> {
    val apps = groups.flatMap { it.apps }.distinctBy { it.yyid }
    val essential = apps.filter { servicePriority(it) < 2 }.sortedBy(::servicePriority)
    val additional = listOf("成绩", "空闲教室", "借阅").mapNotNull { keyword ->
        apps.firstOrNull { it.name.contains(keyword) }
    }
    return (essential + additional).map { it.yyid }.toSet()
}
