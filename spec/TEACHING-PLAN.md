# 教学执行计划查看

入口为「功能 → 其他 → 教学执行计划查看」。原图书馆 Tab 改为「其他」，图书馆座位预约保留。功能仅使用山理工现有教务登录，不单独收集账密，不增加插件契约。

## 页面行为

首次打开，从教务入口页面读取默认年级、学院和专业，查询对应计划。用户可以调整筛选，计划列表按页加载，不自动遍历全校历史计划。选中计划后记住选择，显示课程列表和修读要求两个页签，并提供执行计划 PDF 预览。

课程列表完整读取所有分页后才更新有效缓存，可按学年、学期和课程名/课程号在本地筛选。修读要求显示父子层级、最低学分和子节点关系；已识别为课程节点的条目可展开查询课程。修读要求来自 HTML/内联脚本的文字片段，使用静态解析，不执行学校脚本。不能把计划课程或最低学分解释为个人已修进度或毕业审核结果。

计划选择、课程列表和要求树使用现有 AcademicSnapshotStore，按账号、学校配置和计划隔离。加载失败保留上次完整数据并提示；切换账号或重新登录后重建页面状态，旧请求不能写入新会话。过期错误交由现有教务续登流程。PDF 使用同一 HTTP transport 下载，验证内容类型和文件头，在应用私有缓存内临时保存，以 Android PdfRenderer 分页显示，支持双指缩放、移动和复位；关闭预览后删除临时文件，不上传第三方预览服务。

## 接口与 HAR 依据

根地址为 `https://jw.sdut.edu.cn/jwglxt`，菜单号 `N153540`。下表路径均在 `/jxzxjhgl/` 下，携带 `gnmkdm=N153540`。

| 功能 | 方法和路径 | 关键参数/结果 |
| --- | --- | --- |
| 页面与默认筛选 | GET `jxzxjhck_cxJxzxjhckIndex.html` | `layout=default`，从 select option 读取默认值 |
| 专业计划 | POST `jxzxjhck_cxJxzxjhckIndex.html?doType=query` | `jg_id`、`njdm_id`、`zyh_id`、`dlbs`，返回 items 与分页统计 |
| 课程列表 | POST `jxzxjhkcxx_cxJxzxjhkcxxIndex.html?doType=query` | `jxzxjhxx_id`，queryModel 分页，返回小写业务字段 |
| 修读要求 | GET `jxzxjhck_cxJxzxjhxdyqIndex.html` | `jxzxjhxx_id`，静态提取节点与父子关系并去重 |
| 节点课程 | POST `jxzxjhxfyq_cxJxzxjhxfyqKcxx.html` | `xfyqjd_id`、`jdkcsx=1`，返回大写业务字段数组 |
| PDF | GET `jxzxjhxxwh_cxDyJxzxjhxx.html` | `jxzxjhxx_id`，须为 application/pdf 且有 %PDF- 文件头 |

学院专业联动另用 `/xtgl/comm_cxZydmList.html`，参数 `jg_id`。计划和课程分页保持抓包中的每页 15 条。课程分页校验页码、总量稳定、记录 ID 不重复以及数据完整性，任一中途失败不落盘部分结果。

请求筛选的学年为起始年份，学期为 `3/12`；课程响应的学年为完整学年，学期为 `1/2`，必须分开解析。当前原生课程列表取全量再筛选，因此不会把响应学期码误传给服务器。要求树的其他节点课程属性尚无请求样例，不推测其课程明细接口。

已核对 HAR 的原始表单正文：排序值为 `queryModel.sortName=jyxdxnm%2Cjyxdxqm%2Ckch+`，是一次表单编码。代码以 `jyxdxnm,jyxdxqm,kch ` 交给 FormBody 编码，不能把参数展示中的 `%2C` 再编码一次。

HAR 曾报告某计划 153 条课程、11 页，但只抓到第一页；不能将抓包内容视为完整课程清单。要求树有多个显示分支重复生成节点。PDF 有有效二进制响应，同 URL 也有无正文记录；不能仅靠 HTTP 200 判断成功。框架 userModel、账号和认证材料不进入解析模型、日志、样例或提交。

## 验证

TeachingPlanTest 使用构造的脱敏响应，覆盖完整分页、重复页、空页、变化总数、错误页码、坏记录、明确空列表、大小写字段归一化、响应学期码、静态树解析/去重/循环、默认筛选、会话失效/替换（含分页中替换）和 PDF 校验。

本轮运行 `./gradlew :app:testDebugUnitTest :app:assembleDebug`，全量 1521 项测试通过、Debug 构建通过。最后补充分页期间会话替换用例、完善节点请求取消和课程展示后，再运行 TeachingPlanTest、SdutStudyTest 定向回归及 assembleDebug，均通过。构建和测试缓存使用 D 盘。

真机仍需核对校内外访问、当前专业默认匹配、跨账号、会话过期续登、长列表/层级展示、缓存与离线、PDF 翻页缩放及后台切换。没有重放 HAR 的在线请求；离线分析和单元测试不等同于在线验收。未提交或推送源码、未发布 APK。
