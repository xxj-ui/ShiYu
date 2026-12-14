# 推送门禁：本地 pre-push 钩子 + GitHub Actions

## 为什么这样设计

GitHub **没有服务端 pre-push 钩子**。`git push origin main` 一旦发出，代码就在仓库里了，CI 跑完只决定"红灯还是绿灯"，拦不住这次推送。

在"只用 main 直推"的工作方式下，能事前拦住的位置只有本机：

```
本地 --(pre-push 钩子跑单测)--> 通过才放行 --> GitHub main --(Actions 跑一遍)--> 绿/红
        ↑ 唯一能 abort 的位置                        ↑ 事后报警 + 干净环境验证
```

如果哪天改成"分支 + PR"，服务端才有第二个拦截点（required status checks），步骤见文末。

## 三个文件

| 文件 | 作用 |
| :--- | :--- |
| `scripts/mvnx.sh` | Maven 包装器。本机 `mvn`/`mvnw` 在 git-bash 下会报 classworlds `ClassNotFoundException`，这里直接 `java -cp <classworlds> launcher` 绕开，并处理 MSYS 路径 → Windows 路径的转换 |
| `.githooks/pre-push` | 推送前跑 `-DexcludedGroups=integration test`，不通过就 `exit 1`，git 会丢弃这次 push |
| `.github/workflows/ci.yml` | push 到 main / PR 时在 GitHub 的干净环境跑同样一命令，外加打包与上传报告 |

## 启用（每台机器一次）

```bash
git config core.hooksPath .githooks
```

验证是否生效：

```bash
git config core.hooksPath      # 应输出 .githooks
sh .githooks/pre-push          # 手动跑一遍，应打印「通过（Xs）：Tests run: N」
```

> 钩子不放在 `.git/hooks/` 而是 `.githooks/`，是为了能被提交进仓库；代价是**新克隆的机器要自己执行一次上面的 config**，否则钩子不生效。

## 日常表现

```
$ git push origin main
>>> [pre-push] 运行单元测试（约 30 秒；跳过用 git push --no-verify）
>>> [pre-push] 通过（8s）：[INFO] Tests run: 54, Failures: 0, Errors: 0, Skipped: 0
```

- 增量编译下约 **8~10 秒**，全量编译约 30 秒。
- 失败时打印前 20 行错误、日志路径，并提示跳过方式。

## 跳过与局限

```bash
git push --no-verify     # 绕过钩子
```

- 钩子是本机自律工具，`--no-verify` 可绕过，且只对当前机器有效。
- 它只用本地 `~/.m2`，验不出"干净环境能不能构建"——那部分由 CI 负责（GitHub runner 是空缓存）。

## 常见问题

| 现象 | 原因 / 处理 |
| :--- | :--- |
| `Unable to create test class ...` | `scripts/mvnx.sh` 里的 `multiModuleProjectDirectory` 是 MSYS 路径（`/d/...`）。已用 `cygpath -m` 转换，若手工改脚本别改回去 |
| 离线模式（`-o`）失败、提示找不到依赖 | 新增了依赖，先联网跑一次：`sh scripts/mvnx.sh -B test` |
| 钩子没反应 | 没执行 `git config core.hooksPath .githooks`，或不在仓库根目录推送 |
| CI 上同一个测试失败、本地通过 | 本地有 `.env` / 本地服务；确认该测试是否应打 `@Tag("integration")` |

## 升级到「服务端强制」（多人协作或想练 PR 流程时）

1. 确认至少一次 CI 成功，让 `unit-test` 这个检查出现在列表里；
2. `Settings → Rules → Rulesets`（或 `Branches → Branch protection`）保护 `main`：
   - Require a pull request before merging
   - Require status checks → 勾 `unit-test`
   - Do not allow bypassing the above settings
   - **Required approvals 必须设为 0**：GitHub 不允许自己 approve 自己的 PR，设 1 会永远合不了；
3. 之后 `git push origin main` 会被拒绝，必须走分支 + PR + 绿 + 合并。

注意勾选的检查名绑定的是 `ci.yml` 里 `jobs.unit-test.name`，改名会让绑定失效（表现为"永远等待一个不存在的检查"）。
