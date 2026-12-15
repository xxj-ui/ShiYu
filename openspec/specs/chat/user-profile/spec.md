# chat/user-profile Specification

## Purpose
定义模型可以记住用户什么、怎么记、记错了怎么删：档案卡只由工具写入、按 `kind` 归并覆盖、受长度与敏感信息约束，只用于表达与偏好，永不作为知识库证据。

## Requirements

### Requirement: 档案卡只能通过工具写入

系统 SHALL 只接受 `save_profile(kind, content)`、`delete_profile(kind)`、`list_profile()` 三个工具操作修改档案卡；后端 MUST NOT 自行推断并写入任何条目。

#### Scenario: 模型主动保存
- **WHEN** 用户陈述「我是做 Java 后端的」且模型调用了 `save_profile`
- **THEN** 该信息以归并后的 `kind` 写入档案卡，回答继续正常输出

#### Scenario: 模型未调用工具
- **WHEN** 一轮问答中用户陈述了个人信息但模型没有调用工具
- **THEN** 档案卡无任何变化

#### Scenario: 无个人信息
- **WHEN** 一轮问答中用户没有陈述任何自身信息
- **THEN** 档案卡无变化，且不产生工具调用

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

### Requirement: 写入量受上限约束

系统 SHALL 每次提问最多执行 8 次连续工具调用、最多写入 3 条档案卡。达到任一上限后 MUST NOT 再执行工具，直接要求模型基于已有信息作答。

#### Scenario: 单轮写入超过上限
- **WHEN** 模型在同一轮内第 4 次请求写入档案卡
- **THEN** 系统不再执行写入，回填上限提示，模型继续输出回答

#### Scenario: 工具调用超过上限
- **WHEN** 模型在同一轮内第 9 次请求调用工具
- **THEN** 系统不再执行工具，要求模型直接作答，本轮正常结束

### Requirement: 敏感信息必须被拒绝

系统 SHALL 在写入前检查内容，命中手机号、身份证号、密钥样式（`sk-` 前缀、`Bearer ` 开头）、或密码类字段名时 MUST 拒绝写入，并向模型回填拒绝原因；模型对同一内容重试写入 SHALL 被同样拒绝。

#### Scenario: 写入手机号
- **WHEN** 模型尝试把「手机号 138xxxx1234」写入档案卡
- **THEN** 该次写入被拒绝，档案卡无变化，模型收到拒绝结果后继续作答

#### Scenario: 写入密钥
- **WHEN** 模型尝试把 `sk-` 开头的字符串写入档案卡
- **THEN** 该次写入被拒绝，且该字符串不出现在任何日志与档案卡中

### Requirement: 档案卡注入系统提示词且受预算约束

系统 SHALL 每轮把该用户的全部档案卡注入系统提示词的档案段，总长度 ≤300 字、条数 ≤12。超出时 SHALL 按 `updated_at` 从旧到新丢弃，并在档案段注明被省略的条数。

#### Scenario: 预算内正常注入
- **WHEN** 档案卡共 5 条、合计 180 字
- **THEN** 5 条全部出现在系统提示词的档案段中

#### Scenario: 超出预算
- **WHEN** 档案卡共 15 条、合计 420 字
- **THEN** 注入内容 ≤300 字且 ≤12 条，被丢弃的是 `updated_at` 最早的条目，档案段末尾出现「另有 N 条已省略」

#### Scenario: 档案卡为空
- **WHEN** 用户没有任何档案卡条目
- **THEN** 系统提示词中不出现档案段，也不出现占位文字

### Requirement: 档案卡不参与检索与引用

档案卡内容 MUST NOT 作为检索输入、MUST NOT 出现在参考资料区、MUST NOT 改变本轮引用编号与条数。

#### Scenario: 引用不受档案卡影响
- **WHEN** 同一问题在有档案卡与无档案卡两种情况下各问一次
- **THEN** 两次的检索片段、引用条数与编号一致

### Requirement: 档案卡跨会话保留

档案卡 SHALL 按用户维度存储，与具体会话无关；删除或结束某个会话 MUST NOT 删除该用户的档案卡。

#### Scenario: 新会话仍然记得
- **WHEN** 用户在新会话中问「我是做什么的」
- **THEN** 模型能基于注入的档案段回答，无需用户重复陈述

#### Scenario: 只读接口
- **WHEN** 调用 `GET /api/profile?userId=1`
- **THEN** 返回该用户的全部条目（`kind`、`content`、`revision`、`updated_at`），条数与数据库一致；系统不提供写入或删除的 HTTP 接口
