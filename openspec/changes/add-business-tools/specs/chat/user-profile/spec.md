# chat/user-profile Specification

## MODIFIED Requirements

### Requirement: kind 归并与覆盖

系统 SHALL 在写入前把 `kind` 小写化并按配置的别名表归并到白名单中的规范名；同 `user_id` 下 `kind` 唯一，同 `kind` 再次写入 SHALL 覆盖旧内容、`revision` 加 1、并记录该次写入依据的消息标识。

#### Scenario: 别名归并

- **WHEN** 模型先后以 `kind=称呼偏好` 与 `kind=称呼` 写入
- **THEN** 档案卡中该用户只有一行，`kind` 为归并后的规范名，`revision` 为 2

#### Scenario: 不在白名单的 kind

- **WHEN** 模型以白名单之外的 `kind`（例如旧的 `职业`）写入
- **THEN** 系统拒绝写入，并向模型回填拒绝原因与当前白名单取值，回答继续输出

#### Scenario: 覆盖保留溯源

- **WHEN** 某一 `kind` 的内容被覆盖
- **THEN** 该行的 `source_message_id` 指向最近一次写入所依据的用户消息
