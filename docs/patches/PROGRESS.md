# Metrolist 补丁进度

本文件记录 [Metrolist-Patches](https://github.com/JulesYu777/Metrolist-Patches) 的实施与验证状态。它是非官方补丁仓库，基于官方 v14.0.1、提交 `c7b6590d3b45d5acd1875608794fb8aef37b8d49`，沿用仓库根目录的 [GPL v3 许可证](../../LICENSE)。上游代码、贡献者归属与许可声明予以保留。

## 修复范围

| 编号 | 修复目标 | 当前状态 | 尚需确认的行为 |
| --- | --- | --- | --- |
| F01 | 将握手 EOF 断流归入网络错误，保留超时及证书错误分类 | 已实施并通过独立静态审查：`e7909efd` | 运行异常链回归测试 |
| F02 | 监测播放客户端实际使用的 `ProxySelector` 路线 | 已实施并通过独立静态审查：`4a372cea` | 运行代理、DIRECT 和路线变化回归测试 |
| F03 | 将 HTTP 429 与剩余等待时间传递到播放器分类和提示 | 已实施并通过独立静态审查：`dcf63cff` | 运行限流、到期、取消及界面资源回归测试 |
| F04 | 保留解析与 IO 交接期间用户发出的暂停/恢复意图 | 已实施并通过独立静态审查：`c958239b` | 运行初始选曲、暂停竞态、同步播放和播客定位回归测试 |
| F05 | 隔离可恢复的历史数据库读写失败 | 已实施并通过独立静态审查：`30105e2a` | 运行父协程存活、后续历史记录、取消及程序错误传播测试 |
| F06 | 补齐 Windows 真实测试和最终 ZIP 启动门禁 | CI 实现已提交，针对性 Python 检查通过 | 远程 Windows JVM/共享测试、DPAPI 实测、最终 ZIP 启动与退出检查 |

F01 至 F05 的代码与回归测试已集成。静态审查不等于编译或运行测试通过；下表记录实际执行结果。

## 已完成的 CI 工作

- `verify-windows.yml` 使用 GitHub 托管的 `windows-latest`，无需上游组织 runner 或音乐服务凭据；计划执行共享模块和桌面 JVM 测试，并拒绝缺失、失败或跳过的 DPAPI 测试结果。
- 稳定版发布门禁要求对应源码提交的 Windows 验证成功。最终 Windows ZIP 必须执行启动检查；没有交互桌面时返回失败。
- 非官方仓库自动运行独立 Windows 验证；上游 CI、Nightly、标签发布及报告标签任务自动跳过。手动构建入口保留，其原有 runner 和发布凭据要求仍然适用。
- 实现提交为 `5fdb655c` 与 `882bc505`。

## 实际验证记录

| 检查 | 结果与范围 |
| --- | --- |
| CI 补丁针对性 Python 测试 | 最新复跑 33 项通过：5 项 Windows 验证规则、23 项可在本机运行的 CI 门禁测试、5 项 Windows smoke 脚本逻辑测试。不是整个测试套件通过。 |
| POSIX shell 测试 | 明确使用 Git Bash 后，另 5 项检查通过；测试源码与断言未修改。系统的 WSL bash 启动器不能作为本机可用的 Bash。 |
| 非官方仓库任务隔离回归 | 29 项 Python 检查通过；与前一组存在重叠，不累计为新的总覆盖数。 |
| 静态检查 | 修改的 Python 文件语法、文档本地链接和 `git diff --check` 通过。 |
| 实际 Gradle / Kotlin 测试 | 尚未运行；运行时补丁集成后需执行。 |
| GitHub Actions Windows 首次运行 | [46889544763](https://github.com/JulesYu777/Metrolist-Patches/actions/runs/46889544763)，提交 `30105e2a`：失败于 PowerShell 拆分未引用的 `-Pmetrolist.sourceRevision=` 参数，未进入 Kotlin 编译与测试。已加引号并补充回归检查，需重新运行。 |
| GitHub Actions Windows 第二次运行 | [46890512533](https://github.com/JulesYu777/Metrolist-Patches/actions/runs/46890512533)，提交 `e1ab95ed`：应用代码编译完成；两处统计测试的尾随 lambda 误绑定到新增错误报告参数，导致测试编译失败。已改用原 `record` 参数的明确命名调用，保留断言；待再次运行。 |
| Windows GUI、最终制品和真实播放 | 尚未验证。Python smoke 单测没有启动 Metrolist。 |

此前完整 Python 脚本在 Windows 存在 POSIX shell、权限和路径假设导致的失败；上述针对性通过结果不包含这些失败项。本机未执行 `actionlint`。后续填写验证结果时，应保留实际命令、对应提交与成功、失败或跳过的状态。

## 尚未解决的观察

曾出现的窗口恢复未响应仍缺少可证实的根因，本补丁状态不能作为该问题已解决的依据。网络断路、代理线路或上游服务中断本身也不能由这些代码改动保证消失；补丁目标是改善识别、恢复和用户操作的一致性。

后续执行相关 Gradle 测试、Windows 工作流和最终 ZIP 检查，按实际结果更新本文件。
