# 沙梨+ 更新与反馈接入

## 当前行为

配置入口为 [ServiceEndpoints.kt](../app/src/main/java/cn/bg7qvu/sdutplus/network/ServiceEndpoints.kt)。两个主机名独立设置，填写纯域名，不带协议、端口或路径。客户端构造 HTTPS 地址。当前两个值均为空。

| 配置 | 留空时 | 后续自建路径 |
| --- | --- | --- |
| `FEEDBACK_HOST` | 用户点击后用浏览器打开 [沙梨+ Issues](https://github.com/LarkerO/sdutplus_app/issues) | `/feedback/` |
| `UPDATE_HOST` | 不发起检查，清除旧清单、下载任务、已下载文件和偏好 | `/updates/stable.json`、`/updates/test.json` |

快捷反馈与“最近错误 → 复制并反馈”共用同一地址。后者按用户操作先复制本地日志。链接不携带日志、学号、设备标识或其他查询参数。GitHub Issues 可能公开，发布前请删去个人信息。自建反馈页面应提供私密提交、处理进度和回复查询。

设备激活、地图、学校适配申请、远程插件目录、脚本下载、旧版反馈接口均已停用或删除。账号数量限制保留在本机。统一认证、个人课表、成绩和考试继续直连学校。节假日参考仍从第三方 holiday-cn 项目按年读取，缓存七天，后续可另做镜像。

## 第二阶段启用更新

1. 准备独立 HTTPS 静态站。按版本和摘要保存 APK，先上传并复核各 ABI 产物，再原子替换清单。支持 Range 和稳定的 ETag，所有镜像与跳转均要求同一个已配置主机。
2. 确定正式 Android 签名证书，在发布环境单独保管清单签名私钥。把公钥以 keyId 到 Base64 SPKI 的映射写入 `app/src/main/assets/app-update-keys.json`。当前为空对象。使用自有证书指纹校验发布产物。
3. 保留 schemaVersion 2 ECDSA 验签。按渠道、包名、revision、versionCode 和最低 Android 版本校验，拒绝降级及同版本替换。下载后复核大小、SHA-256、ABI、包名、版本和已安装证书。旧应用的签名与安装包不能复用。
4. 自建分发脚本须与客户端路径、允许域名、密钥 ID 对齐。完成发布一致性检查、故障恢复和预发布验证后，再恢复设置入口及启动检查。现有检查逻辑自动间隔六小时，手动可跳过间隔。只改域名不会启用界面和发布流程。
5. 测试无配置、无网络、更新可用、验签失败、错误包名、旧缓存、断点恢复、跨域重定向和用户取消安装。使用脱敏配置，更新当前默认关闭状态的测试。

## 回归检查

构建后分别对双架构拆分包运行 `python scripts/check_service_boundaries.py --apk app/build/outputs/apk/debug/app-arm64-v8a-debug.apk` 与 `python scripts/check_service_boundaries.py --apk app/build/outputs/apk/debug/app-armeabi-v7a-debug.apk`。检查生产源码、构建配置、工作流和 APK，包括 DEX、二进制资源和内置插件。该检查不替代真机验证。真机需覆盖冷启动、登录、课表刷新、反馈跳转和后台任务，核对实际访问的主机名，避免保存会话内容。
