# 沙梨+ 分发工具

本目录保留分块下载与 HTTP Range 测试。原分发域名、旧版 APK 迁移记录及上游证书指纹已移除。当前不会部署 Worker、上传 APK 或推送更新清单。

运行 `npm ci --ignore-scripts` 和 `npm test` 可在本地验证下载行为。正式交付前需根据[接入说明](../spec/APP-UPDATES.md)建设自有站点，并满足[发布检查](../spec/PLUGIN-PLATFORM-RELEASE.md)。现存 Python 分发模块用于验证产物和测试分发逻辑，未配置目标时拒绝部署。
