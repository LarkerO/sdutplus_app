# 沙梨+ 开发约定

## 产品边界

沙梨+ 是山东理工大学 Android 客户端，包名与命名空间为 `cn.bg7qvu.sdutplus`。沿用 Compose 界面和现有课表、成绩、考试、设置功能。教务仅面向本校新正方。不要重新引入多校管理、选退课、抢课、插件商店、匿名使用统计、问卷投放、公告中心或只读演示模式。

## 修改前

- 登录、课表或成绩改动先读 [教务规范](spec/SDUT-ACADEMIC.md)。理工通迁移范围与验收标准见 [功能迁移分析](spec/LIGONGTONG-MIGRATION.md) 和 [近期计划](docs/SDUT-MIGRATION.md)。
- 处理作息、提醒和桌面组件时参考 [作息预设](spec/SCHEDULE-TIME-PRESETS.md)。
- 修改插件契约、SDK 可见行为、审核流程或准备发布前，先读 [发布规范](spec/PLUGIN-PLATFORM-RELEASE.md)。更新服务迁移另见 [更新服务](spec/APP-UPDATES.md)。

## Git 提交规范

- 提交信息必须遵守 [约定式提交 1.0.0（Conventional Commits）](https://www.conventionalcommits.org/zh-hans/v1.0.0/)。首行格式为 `类型(范围): 描述`，范围可省略，使用英文冒号并跟一个空格。
- 新功能用 `feat`，修复缺陷用 `fix`。文档、测试、重构等按实际内容选用 `docs`、`test`、`refactor` 等类型。阶段编号可写在描述中，例如 `feat(schedule): 接入实验课表同步`、`docs(spec): 补充 P1 迁移验收清单`。
- 正文和脚注可选，与前一部分用空行分隔。破坏性变更必须在冒号前加 `!` 并在描述中说明影响，或在脚注中使用 `BREAKING CHANGE: 变更说明`。

## 验证与交付

- 使用仓库 Gradle Wrapper。常规验证运行 `./gradlew :app:testDebugUnitTest :app:assembleDebug`。单独验证山理工适配可用 `./gradlew :app:testDebugUnitTest --tests cn.bg7qvu.sdutplus.academic.SdutStudyTest`。
- 使用模拟响应或脱敏样例。不要在代码、测试、日志、截图或提交中写入真实账号、密码、Cookie、认证票据或签名私钥。
- 报告实际通过的测试、失败项和未实测的设备场景。推送源码、发布 APK、部署服务分别按用户授权执行。
