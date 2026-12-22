# 沙梨+

面向山东理工大学的 Android 教务客户端。采用原版 Compose 界面，底部依次为课表、待办、成绩、功能和设置。「功能」提供图书馆座位预约和智慧体育入口，手动同步后可在待办查看跑步进度、在学期成绩查看体测明细。在「设置 → 课程与平台」管理课程、平台登录与截止提醒。可从成绩页查看考试安排，桌面课表、提醒和手动调课沿用原有实现。

首次使用可直接进入主页并调整设置。推荐选择“统一认证登录”，验证成功后账号与密码加密保存在本机，用于自动续登，可在“设置 → 账号”删除。遇到拦截或验证码会切换到学校网页，也可直接选择网页登录、独立教务密码或手动 Cookie。课表首周和上课时间可以在课表设置中校正。

应用 ID 和命名空间均为 `cn.bg7qvu.sdutplus`。与原版是两个独立应用，原版账号、课表缓存和桌面组件不会自动迁入。

## 本地构建

使用 JDK 21、Android SDK 37.0 和仓库提供的 Gradle Wrapper。

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest --tests cn.bg7qvu.sdutplus.academic.SdutStudyTest
```

默认 Debug 保留系统 WebView、QuickJS 和两种 ARM 架构。插件滑块匹配使用本地像素算法。需要插件专用 Gecko 浏览器、ONNX 模型或对应设备测试时，给构建和测试命令加上 `-PfullDebug=true`。Release、Benchmark 和 UI Preview 仍包含完整运行时。

```powershell
.\gradlew.bat -PfullDebug=true :app:assembleDebug
```

两种 Debug 共用输出路径。若从旧版增量构建后 APK 仍然偏大，运行 `.\gradlew.bat :app:clean :app:assembleDebug` 重新打包，清除旧 APK 中的空闲空间。

[更新与反馈接入](spec/APP-UPDATES.md) · [近期迁移与验收计划](docs/SDUT-MIGRATION.md) · [发布协同要求](spec/PLUGIN-PLATFORM-RELEASE.md) · [English](README.en.md)

本项目基于 [教务助手](https://github.com/znjhahaha/zhengfang-apk)，沿用 [GPL v3](LICENSE)。山理工教务流程参考本地理工通 web-150。历史发布记录与部分测试保留上游背景，不能用来判断沙梨+ 的功能范围。
