# 构建 Metrolist Windows 补丁

这是基于 Metrolist v14.0.1 的非官方 Windows 补丁，当前版本为 `14.0.1-patch.1+community`。沿用 GPL-3.0，原项目版权和贡献者署名保留。

## 自动构建

`Windows Verification` 在 `main` 上全部通过且真实 DPAPI 测试未跳过后，`Build Metrolist Patch` 会检出同一提交，复核 GitHub 的验证结果，再构建 Windows x64 portable ZIP。只有最终 ZIP 的启动与退出检查也通过，才上传 `Metrolist-Patch-Windows-x64` 制品。

也可在 Actions 页面手动运行 `Build Metrolist Patch`；对应提交仍须先通过 Windows 验证。工作流不需要上游组织的 runner 或私有服务密钥。

## 本机构建

需要 Windows x64、Temurin JDK 25、Python 3，以及 `metro-wv2-helper/global.json` 指定的 .NET SDK。Gradle 使用仓库自带 Wrapper。

```powershell
git clone --recurse-submodules https://github.com/JulesYu777/Metrolist-Patches.git
cd Metrolist-Patches
git submodule update --init --recursive
./gradlew.bat :shared:desktopTest :desktopApp:jvmTest --no-daemon --no-configuration-cache
python scripts/verify_windows_test_results.py shared/build/test-results/desktopTest

dotnet run --project metro-wv2-helper/tests/LoginCompletion.Tests.csproj --configuration Release
dotnet publish metro-wv2-helper/metro-wv2-helper.csproj --configuration Release --runtime win-x64 --self-contained true --output desktopApp/src/desktopMain/resources/windows '-p:PublishSingleFile=true' '-p:IncludeNativeLibrariesForSelfExtract=true' '-p:DebugType=None' '-p:DebugSymbols=false' '-p:PublishReadyToRun=true'

$patchRevision = git rev-parse HEAD
./gradlew.bat :desktopApp:assembleWindowsRelease '-Pmetrolist.debug=false' '-Pmetrolist.desktop.arch=x86_64' "-Pmetrolist.sourceRevision=$patchRevision" --no-daemon --no-configuration-cache --no-scan
python scripts/desktop_smoke.py dist/Metrolist-Desktop-Windows.zip --output build/patch-smoke
```

按顺序执行，仅在前一步退出码为 0 时继续。输出是 `dist/Metrolist-Desktop-Windows.zip`；启动测试使用独立临时配置，不读取现有播放器数据库。完整源码获取需保留 submodule，不能只下载不含 submodule 内容的源码 ZIP。

## 补丁包的服务配置

- 桌面更新源指向本补丁仓库，避免更新回官方版本后丢失补丁。
- 版本保留 `+community` 元数据，沿用上游已有的构建规则关闭 Sentry 崩溃上报；不会向上游 Sentry 项目发送补丁版的崩溃日志。
- 构建未配置官方 Last.fm 和 Lyprio 的私有服务凭据。对应 Last.fm 登录/scrobble、Lyprio 服务不可用；其他已配置的音乐和歌词功能仍使用原代码。
- 自动构建制品包含许可证、精确源码提交和 SHA-256 校验文件。用户运行 portable 包无需另装 .NET，登录 helper 已自包含发布。

实际验证结果见 [进度记录](PROGRESS.md)。工作流定义存在不代表该次构建已经成功。
