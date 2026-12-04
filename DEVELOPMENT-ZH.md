# 按启动配置查看 GOST 日志 · 二次开发说明

基线：[WZHNKSA/gost-android `16f05e1`](https://github.com/WZHNKSA/gost-android/tree/16f05e1513e9591b43d0946549fd488f04aab13f)。这份修改没有替换 GOST 内核、ABI 二进制或修改现有代理参数。

## 构建自己的测试版

1. 解压完整工程（或在基线上用 `git apply gost-per-config-logs.patch`）。用 Android Studio 打开包含 `settings.gradle.kts` 的目录，安装 Android SDK Platform 35，Gradle JDK 选 17，使用仓库自带 Wrapper。选择 app 的 **debug** 变体，点 **Run** 安装。也可从项目根目录执行：Linux/macOS `bash gradlew :app:testDebugUnitTest :app:assembleDebug`；Windows `gradlew.bat :app:testDebugUnitTest :app:assembleDebug`。产物在 `app/build/outputs/apk/debug/`，多数新手机选 arm64-v8a，不确定可选 universal。
2. 或者把修改提交到你自己的 GitHub fork **默认分支**（不要漏掉 `.github/workflows/debug-apk.yml`）；在 Actions 启用工作流，选择 **Debug APK → Run workflow**。成功后下载该次运行的 **gost-debug-apks** artifact。这个流程只读仓库、无需填 release secrets、不创建 Release。一次性 CI 调试签名不保证不同运行间可以覆盖安装；要连续升级请在本机保留同一测试签名或管理自己的正式签名。
3. 调试版包名 `org.mingy.gost.local`，可与原版并存，两者不共用配置、日志或偏好。无需卸载原版。测试时停掉原版相同监听，或先用不同端口。正式 release 仍按原 README 配置自己的 keystore，请不要提交私钥、密码和真实代理配置。

## 上手验证

- 在手机上开两个测试启动配置，例如 A 写 `-L http://127.0.0.1:18081`，B 写 `-L http://127.0.0.1:18082`。使用未占用端口；只绑定回环。分别启动，在首页点 A/B 名称查看日志。检查输出是否对应各自端口；清空 A 不应影响 B。暂停 A 的显示不停止 GOST，恢复时显示最新一段。可先用这个办法测试控制台，不用迁移正式账号。
- 你的 JSON 如果已经写 `log.output: logs/gost-all.log`，**控制台为空或只有启停信息是正常的**。JSON 要由 `.launch` 的 `-C` 实际引用，不能直接把 JSON 全文粘进启动参数。要在测试版迁移，可先启动一次 App，使用 Android Studio 的 **Device Explorer**，在可调试包的 `/data/data/org.mingy.gost.local/files/config/` 下创建 `profiles/`、`logs/` 子目录，把 `gost-all.json` 上传到 `profiles/`；从 App 新建 `.launch`，内容为 `-C profiles/gost-all.json`，保存后启动。**不是自动读取 Download**，不要把带认证信息的 JSON 提交进 GitHub。
- 打开该 `.launch` 的日志页，点 **日志文件**。支持简单的 `-C relative.json`，读取相对于 GOST 工作目录 `files/config/` 的 `log.output`；启动文件和 JSON 当前各限 64 KiB，展示当前活动日志的末尾至多 64 KiB。只接受 App 私有配置目录中的普通文件。**不支持 YAML/复杂参数的文件预览，不影响 GOST 原本运行这些配置。** 请用 `.log` 等日志扩展名，不把 `.json` 配置文件当日志读；不解压归档、不跟踪文件、不删除文件；发生轮转可以手动刷新。多个配置如果故意写同一路径，文件内容本来就是混合的，请使用不同输出文件名。
- 复制和导出的是所选来源当时的快照，按从旧到新的顺序；界面为方便看最新信息，按从新到旧显示。文件预览最多展示 500 行，每行最多展示 4096 个字符单元；导出并非整个原始日志或压缩归档。导出到系统文件选择器指定的位置，不需 root。日志可能含地址/认证信息，分享前先检查。
- 真机稳定性测试请使用相同业务负载，分别测试停留在首页、在日志页、锁屏后台。若再卡住，先从另一端测转发是否还能用，再记录 App 界面是否响应，用 Android Studio Profiler 对比 App Java 堆曲线。只看界面是否滚动，不能判断 GOST 子进程是否退出。

## 改动入口

- `ShellThread.kt` / `BoundedLines.java`：从进程管道分块读取；超长行只保留前缀，继续排空剩余内容，不让一条异常日志分配无限内存。停止和退出时清理对应实例，避免把已退出配置一直显示为运行中。
- `ShellService.kt`：原来把所有 stdout/stderr 行逐条追加为一个长字符串。改为按启动文件名写入独立队列，不广播每一行；不再把可能含认证信息的完整命令记录到 logcat。
- `ConfigLogs.java`：同步的有界队列，以较早触及的限制为准：每配置 500 行、65536 个 UTF-16 单元（含换行），单行 4096 单元；整项最多保留最近访问的 32 个配置，淘汰不停止进程。版本未变不拼接快照。清除只影响选中的内存队列。
- `MainActivity.kt` / `ConfigLogScreen.kt` / 中英文 strings：从配置行打开日志页，首页只订阅进程状态。前台可见的控制台每 500 ms 最多更新一次；可暂停、复制、导出、清除。服务销毁、进程重启或缓冲淘汰后不保证控制台历史还在。配置改名按新文件名开始记录。首页和启动入口只接受 `.launch`，不会把 JSON 或日志文件误当作启动参数；如用过非标准命名，请把启动参数文件改为 `.launch`。
- `ConfigFileTail.kt`：只读单次文件尾部快照。长期存档和 gzip 交给 GOST 自身的 [`log.rotation`](https://gost.run/tutorials/log/)，App 不另外常驻落盘，避免重复写文件。
- `app/build.gradle.kts`、`.github/workflows/debug-apk.yml`：独立包名和调试签名、手动构建和测试。Debug 不需要 release keystore；正式发布仍需签名。
- 验证边界：开发环境实际运行了 10 项 JVM 单测，并在 32 MiB JVM 堆上向两个配置交替写入 100 万条合成记录，最终各保留最近 500 行。没有构建 APK 或验证真机 UI、SAF、文件预览、长时间转发；不把这些结果当作真机稳定性结论。
- 测试：`ConfigLogsTest.java` 和 `BoundedLinesTest.java` 为普通 JVM 测试；文件读取涉及 Android 平台 API，`ConfigFileTailTest.kt` 通过连接测试设备后执行 `:app:connectedDebugAndroidTest` 验证。旧项目的示例测试与业务回归测试应分开看待。
