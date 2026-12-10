# ApkSignatureKillerX — 签名与完整性分析平台升级计划

> 文档类型：架构与实施计划  
> 目标仓库：`msmt2018/ApkSignatureKillerX`  
> 目标分支：`main`  
> 状态：规划中；本文不是实现完成报告  
> 适用范围：项目重构、源码审计、APK 签名结构分析、运行时观测、网络数据血缘、授权 DEMO 验证

---

## 1. 目标与边界

### 1.1 升级目标

将当前以运行时修改和多种拦截逻辑为中心的实现，调整为可审计、可复现、可扩展的 Android APK 签名与完整性分析平台。平台应回答以下问题：

1. APK 使用了哪些签名方案，签名材料和证书链分别是什么？
2. 应用在 Java、Framework、Native 和文件解析层分别读取或计算了什么？
3. 哪些数据被转换为摘要、布尔值、版本标识或业务状态？
4. 哪些数据进入了请求构造流程；在授权测试环境中，客户端发送的字段与服务端收到的字段是否一致？
5. 客户端本地检查、平台签名验证、远程完整性令牌验证和业务授权决策之间有什么关系？
6. 结果是否有足够证据支撑，哪些结论仍待动态验证？

### 1.2 明确不作为升级目标的能力

本计划不安排以下能力的新增、强化或产品化：

- 将第三方 APK 的真实签名验证结果替换为指定证书或指定布尔结果。
- 隐藏 Hook、注入、调试、挂载或运行时修改痕迹。
- 绕过或伪造第三方 RASP、Play Integrity、硬件证明或远程服务端验证。
- 修改第三方网络请求/响应，使服务端接受不真实的签名或完整性结论。
- 为未经授权的第三方应用提供可直接部署的规避方案。

仓库现有涉及上述方向的代码必须先进行风险登记和隔离评估。可保留的部分应转为只读诊断、测试夹具或明确限定在自有 DEMO 中的可控实验组件；无法满足边界的部分应停用或移除。对历史实现的记录不等于认可其继续启用。

### 1.3 证据等级

文档、测试和报告统一使用以下标记：

| 标记 | 含义 | 使用要求 |
|---|---|---|
| 已由源码确认 | 当前已读取的源码或仓库文档明确支持 | 附文件路径、符号名和行号/提交 |
| 仓库自述 | README/STUDY 中的作者陈述 | 不得描述成独立复测结果 |
| 静态推断 | 根据控制流、数据流或 API 用法推导 | 明确标记推断 |
| 待动态验证 | 需要设备、日志、抓包或 DEMO 复测 | 不得写成已完成 |
| 已验证 | 有可复现命令、环境信息和真实输出 | 保存原始证据 |
| 不适用/受限 | 平台、权限、设备或授权范围不允许验证 | 记录原因 |

---

## 2. 当前仓库基线

### 2.1 当前目录与技术形态

根据当前 `main` 分支仓库树，项目主要包含：

- `app/`：Android 演示应用。
- `killerx/`：Android Library，包含 Kotlin 运行时逻辑和 JNI/C 实现。
- `host/`：主机侧 ADB 通信、探测和辅助脚本。
- `docs/`：截图、设备测试材料和 Play Integrity 结果样例。
- `STUDY.md`：研究背景、历史设计、技术参考和已知限制。
- 根目录 Gradle Kotlin DSL 构建文件。

当前 `killerx` 的 Kotlin 源码包括 `SignatureKillerX.kt`、`PackageManagerHook.kt`、`ApkRedirector.kt`、`MessageDigestHook.kt`、`NetworkSignatureInterceptor.kt`、`ContentProviderHook.kt`、`DeviceSpoof.kt`、`PlayIntegrityBypass.kt`、`CodeIntegrityBypass.kt`、`PairIPNeutralizer.kt`、`ProbeEvasion.kt`、`RASPKiller.kt` 等；Native 侧包括 `killerx.c`、`seccomp_trap.c` 和 `svc_killer.c`。

这表明当前模块同时承担初始化编排、运行时修改、文件访问处理、Native 低层处理、探测规避和网络处理等多种职责，缺少清晰的只读分析边界、统一事件协议和独立验证层。

### 2.2 当前实现暴露出的架构问题

1. **职责耦合**：一个安装入口串联多个不同生命周期和不同失败模式的组件。
2. **成功状态不可信**：初始化流程不能仅凭调用结束就宣告全部能力安装成功；必须逐项记录状态、错误和回滚结果。
3. **修改与观测混杂**：当前部分组件会改变被测进程的可见数据，导致分析工具无法区分原始事实与工具造成的变化。
4. **缺少数据血缘**：签名读取、摘要计算、请求构造、响应解析和业务结果之间缺少统一关联 ID。
5. **缺少结构化证据**：日志文本不足以表达来源、时间、调用链、数据敏感级别、原始值摘要和验证状态。
6. **Native 稳定性风险**：文件描述符、短读、缓冲区边界、线程安全、ABI 和 Android 版本差异需要单独审计。
7. **验证矩阵不完整**：仓库中有设备测试叙述和截图，但必须把设备、系统版本、构建变体、安装来源、测试 APK 哈希和原始输出关联起来。
8. **依赖与 API 风险**：隐藏 API、反射、内部缓存和底层系统接口可能随 Android 版本变化，必须从核心分析模型中解耦。

### 2.3 现有测试材料的使用原则

README/STUDY 中关于 Pixel、Samsung、redroid、Device Farm、Firebase Test Lab、VMP、SVC 和 Play Integrity 的描述属于仓库自述或历史研究记录。升级后应逐项补齐：

- 测试设备型号、API Level、Build Fingerprint、ABI。
- APK SHA-256、包名、versionCode、签名证书 SHA-256。
- 安装来源、安装方式、构建变体。
- 工具版本、脚本版本、测试开始/结束时间。
- 原始日志、服务端测试记录和结果文件。
- 失败、跳过、权限不足和不可复现原因。

不得只凭截图或 README 描述把测试标记为当前版本已通过。

---

## 3. 已分析的 17Px.java：事实、推断与待补材料

### 3.1 当前可确认的行为

此前提供的反编译文件 `17Px.java` 显示：

- `LIZ(String)` 根据配置选择 new/old 两种 Adler32 计算路径。
- new 路径通过 `LIZIZ(str)` 获取签名区起始偏移；找到时将该偏移交给 `17Pw.LIZ(...)`，未找到时以 `-1L` 表示整文件计算。
- old 路径取得 Signing Block 与 Central Directory 相关偏移，查找 ID `0x7109871a`，即 APK v2 签名方案对应的 Signing Block pair ID；随后把偏移、大小等参数交给 `17Pv.LIZ(...)`。
- `LIZIZ(String)` 从文件尾部读取 EOCD 搜索窗口，查找 ZIP EOCD 标记，取得 Central Directory offset，并在其前方定位 `APK Sig Block 42`，据此计算 Signing Block 起始位置。
- 代码日志将目标运算称为 Adler32，并区分 old/new calculator。

**关键结论：这里观察到的是自定义文件完整性摘要流程，不应将 Adler-32 描述为 APK 数字签名验证。** Signing Block 定位、证书读取、密码学签名验证、文件摘要计算是不同层次，必须分别建模。

### 3.2 当前不能确认的内容

以下内容没有足够源码，不能提前下结论：

- `17Pw.LIZ` 的精确字节范围、分块策略、字节序和最终结果编码。
- `17Pv.LIZ` 如何解释 Signing Block pair、如何拼接或排除数据。
- `16dY` 返回对象的字段语义。
- `18jR`、`16dV` 如何控制 old/new 模式。
- 上层调用者如何消费 `17Px.LIZ()` 的结果：比较常量、写入请求、触发重试还是改变业务状态。
- 自定义 Adler32 与真实 APK 签名校验之间是否存在额外关联。

### 3.3 静态审计关注点

对 `17Px.java` 已识别的解析健壮性风险：

- 单次 `read()` 不保证填满请求长度，应检查实际读取量并循环读取。
- 单次 `skip()` 不保证跳过目标长度，应检查返回值并处理短跳过。
- EOCD 搜索应校验记录结构、偏移范围、磁盘编号及注释长度。
- ZIP64 支持情况尚不明确，应识别 ZIP64 EOCD Locator/Record，不得静默按 32 位偏移处理。
- 所有偏移、长度、加法和乘法都应进行溢出检查。
- Signing Block pair 长度遍历必须限制在已验证的 block 边界内。
- 避免将超大文件剩余区域一次性载入 byte[]；使用有界缓冲和流式摘要。
- 区分解析失败、格式不支持、文件被并发修改、I/O 错误和摘要不匹配。
- 对恶意构造 ZIP/APK 执行资源上限、超时和异常隔离。

### 3.4 下一步必须补充的反编译材料

优先补充并归档：

1. `17Pw` 完整类。
2. `17Pv` 完整类。
3. `16dY` 类型及构造/访问方法。
4. `18jR`、`16dV` 相关配置定义。
5. `17Px.LIZ()` 的所有调用点。
6. 与请求 URL、请求体、响应解析和结果落库有关的调用链。

在这些材料到齐前，17Px 分析状态为“部分完成 / 待补源码”。

---

## 4. 目标架构

### 4.1 分层原则

采用“采集适配器 → 规范化事件 → 关联分析 → 证据存储 → 报告”的单向数据流。采集层默认只读；任何需要改变被测行为的实验必须使用隔离 DEMO 和显式开关，不得混入生产分析路径。

```mermaid
flowchart TD
    A[Android Demo / Authorized App] --> B[Observation Adapters]
    B --> C[Normalized Event Model]
    C --> D[Correlation Engine]
    D --> E[Evidence Store]
    E --> F[Analysis Report]
    G[APK Static Analyzer] --> C
    H[Native Diagnostics] --> C
    I[Owned Test Backend] --> C
    J[Test Harness] --> A
    J --> I
```

### 4.2 建议模块边界

| 模块 | 职责 | 输出 |
|---|---|---|
| `signature-model` | 统一签名、证书、摘要、验证状态和错误模型 | 不可变领域对象 |
| `apk-structure` | 只读 ZIP/EOCD/Central Directory/Signing Block 解析 | 结构化解析结果 |
| `apk-verification` | 使用受支持的验证实现检查 APK 签名方案 | 验证报告 |
| `framework-observer` | 记录授权 DEMO 对 PackageManager 等公开 API 的调用结果 | Framework 事件 |
| `crypto-observer` | 在自有测试代码中记录摘要/证书/签名操作的输入元数据和结果 | Crypto 事件 |
| `native-diagnostics` | 只读记录 JNI 边界、Native 错误、文件 I/O 统计和崩溃信息 | Native 诊断事件 |
| `network-observer` | 在自有客户端测试构建中记录请求字段来源、编码前后长度和响应解析结果 | 网络事件 |
| `test-backend` | 自有服务端的请求接收、验证结果和关联记录 | 服务端事件 |
| `correlation-engine` | 时间线、调用链、数据血缘、跨层关联和差异检测 | 关联图 |
| `evidence-store` | 原始证据、哈希索引、环境元数据和保留策略 | 可复现证据包 |
| `test-harness` | DEMO 生命周期、设备矩阵、测试执行和结果分类 | 测试报告 |
| `reporting` | Markdown/JSON/CSV 报告生成 | 研究报告 |

模块应以纯 Kotlin/JVM 可测试逻辑优先；仅在必须依赖 Android Framework 时才使用 Android Library。APK 解析核心不应依赖 Activity、全局 Hook 或隐藏 API。

### 4.3 依赖方向

- `signature-model` 不依赖 Android、Native、网络或 UI。
- `apk-structure` 只依赖模型与通用 I/O。
- 各 Observer 依赖模型，不互相调用。
- `correlation-engine` 消费事件，不直接控制采集器。
- `evidence-store` 不解释业务语义，只保存、索引和校验。
- `test-harness` 编排测试，不在核心库中安装全局运行时修改。
- `app` 作为 DEMO/可视化入口，不承载核心解析算法。

---

## 5. 统一数据模型与事件协议

### 5.1 核心对象

建议定义以下领域对象：

- `ApkIdentity`：packageName、versionCode、versionName、fileSize、apkSha256、splitName、source。
- `CertificateIdentity`：证书 DER 哈希、Subject、Issuer、序列号、有效期、签名算法标识。
- `SignatureSchemeInfo`：v1/v2/v3/v4/未知、解析状态、证据来源。
- `DigestRecord`：算法、输入范围、输入长度、结果值、计算组件、是否完整读取。
- `VerificationResult`：PASS/FAIL/INDETERMINATE/UNSUPPORTED/ERROR，原因码和证据引用。
- `ObservationEvent`：eventId、traceId、spanId、parentSpanId、timestamp、process、thread、layer、operation、source、result、error。
- `NetworkFieldLineage`：字段名、来源事件、转换步骤、编码方式、最终长度和脱敏摘要。
- `EnvironmentSnapshot`：Android API、Build Fingerprint、ABI、设备标识的脱敏值、应用构建信息和工具版本。

### 5.2 事件通用字段

所有事件统一包含：

| 字段 | 说明 |
|---|---|
| `schemaVersion` | 事件协议版本 |
| `eventId` | 全局唯一事件 ID |
| `traceId` / `spanId` | 跨层关联标识 |
| `timestampUtc` | UTC 时间戳 |
| `processName` / `pid` | 进程上下文（按隐私策略处理） |
| `threadId` | 线程上下文 |
| `layer` | APK/Framework/Crypto/Native/Network/Server |
| `operation` | 规范化操作名 |
| `subject` | APK、证书、文件或请求对象引用 |
| `outcome` | 成功、失败、未知、不支持 |
| `errorCode` | 稳定错误码 |
| `evidenceRefs` | 原始日志/文件/服务端记录引用 |

### 5.3 数据血缘链

重点构建下列关系，而不是只记录单条日志：

```mermaid
flowchart LR
    A[APK / Certificate Source] --> B[Read or Parse Event]
    B --> C[Digest / Crypto Event]
    C --> D[Application Decision]
    D --> E[Request Field Construction]
    E --> F[Serialization]
    F --> G[Owned Test Backend Receipt]
    G --> H[Server Verification]
    H --> I[Response Parsing]
    I --> J[Client Business State]
```

每一步必须保留输入来源和输出引用。对于敏感字段，不保存明文密钥、令牌或个人数据；默认只记录字段名、类型、长度、编码、哈希化关联值和测试环境生成的虚构数据。

---

## 6. APK 文件结构与签名分析

### 6.1 解析范围

只读分析器应覆盖：

- ZIP Local File Header 与数据区域。
- Central Directory。
- EOCD 与 ZIP 注释。
- ZIP64 EOCD Locator/Record。
- APK Signing Block magic 与 size 字段。
- Signing Block 内 pair 的 ID、长度和边界。
- v1 JAR 签名相关 META-INF 条目。
- v2/v3 Signing Block 结构元数据。
- v3 proof-of-rotation 结构的存在性与解析状态。
- v4 `.idsig` 文件的存在性、关联关系和验证状态。

### 6.2 解析器工程要求

1. 所有读取采用精确读取语义，处理短读、EOF 和异常。
2. 采用 64 位偏移；长度计算使用溢出安全检查。
3. 解析前先校验文件长度和最小结构长度。
4. 每个子结构只能读取其父结构声明的边界范围。
5. 为 pair 数量、证书数量、注释长度和总解析字节数设置上限。
6. 不信任文件内部长度字段，不允许其直接控制无界分配。
7. 文件可能在解析期间被替换或修改；记录文件身份和解析前后元数据。
8. 对截断、重叠、越界、重复 ID、异常长度、ZIP64 和畸形结构建立 fuzz corpus。
9. 解析结果和密码学验证结果分开存储。
10. 对不支持的格式返回明确状态，禁止静默降级成“验证通过”。

### 6.3 与成熟验证工具的交叉验证

- 使用 Android SDK Build Tools 中的 `apksigner verify --verbose --print-certs` 作为对照。
- 使用 `apksig` 或其他可信实现作为解析/验证结果的第二参照。
- 比较证书 SHA-256、签名方案、验证状态和错误类别。
- 不自行实现密码学算法替代平台或成熟库。
- 记录工具版本和命令原始输出；不同工具结果不一致时标记为差异调查，不自动选择有利结果。

### 6.4 摘要与签名的语义隔离

必须在 API、文档和 UI 中区分：

- 文件哈希：对明确字节范围做摘要。
- 自定义完整性摘要：由目标应用自行定义的算法、范围和比较逻辑。
- 证书指纹：对证书 DER 编码求摘要。
- APK 签名验证：按签名方案验证签名、证书和内容完整性。
- 远程完整性证明：由平台或远程服务产生并验证的令牌/证明。
- 业务授权决策：服务端基于验证结果和业务规则做出的最终决定。

Adler-32 不得显示为“APK 签名验证通过”。

---

## 7. Android Framework 与密码学观测

### 7.1 Framework 观测

针对自有 DEMO 和明确授权的测试构建，优先使用应用层显式埋点和公开 API 包装器，记录：

- PackageManager 查询的 API 类型、flags、包名和结果状态。
- `PackageInfo.signatures` 与 `SigningInfo` 的可用性和返回数量。
- 当前 APK 路径、split APK 列表和文件元数据。
- API Level 差异、权限异常、包不存在和结果为空等情况。

不把修改系统缓存、替换 Parcelable Creator 或改变其他应用的返回值作为分析平台能力。

### 7.2 Crypto 观测

对自有测试代码中的密码学操作记录：

- 算法名称与 provider。
- 输入数据来源引用和长度。
- 输出摘要长度及脱敏摘要。
- 证书解析是否成功。
- 公钥算法、签名算法和验证状态。
- 异常类型与耗时。

不要采集私钥、会话密钥、认证令牌明文或与分析无关的用户数据。

---

## 8. Native 与 JNI 诊断

### 8.1 目标

Native 层以稳定性诊断和数据边界审计为主，回答：

- JNI 输入输出是否正确处理长度、编码和生命周期？
- 文件读取是否存在短读、错误码丢失或资源泄漏？
- 是否存在越界、整数溢出、Use-after-free、双重释放和竞态？
- 不同 ABI 和 Android API Level 下是否有行为差异？
- Native 解析结果是否能与 Kotlin/JVM 解析结果交叉验证？

### 8.2 当前 C 源码优先审计项

针对现有 `killerx.c`、`seccomp_trap.c`、`svc_killer.c`：

- `killerx.c` 的 `filter_lines` 末行无换行场景需要边界审计；若终止位置等于缓冲区末端，必须证明不会越界写入。
- `read()` 可能返回半行；过滤逻辑不得假设一次读取就是完整逻辑记录。
- 修改读取内容后，返回长度、EOF、errno 和文件偏移必须保持一致的 API 语义；分析模块应避免改变被测进程的 I/O 结果。
- 所有文件描述符、内存、JNI local/global reference 必须有清晰所有权。
- Native 组件应有独立单元测试、ASan/HWASan（设备支持时）、UBSan 和 fuzz 测试。
- 对架构相关代码建立 ABI 编译矩阵；无法验证的 ABI 明确标记不支持。

对于会改变系统调用行为、进程可见状态或其他应用执行结果的逻辑，不纳入本次观测平台的新增实现范围；其历史代码先隔离并进行移除/停用评估。

---

## 9. 网络请求、响应与服务端数据血缘

### 9.1 观测目标

网络分析只针对自有应用、自有 DEMO、自有测试后端或明确授权的测试环境。需要还原：

1. 哪个本地事件产生了某个业务字段。
2. 字段经过哪些转换、编码、序列化步骤。
3. 最终请求的 method、测试域名、路径模板、Content-Type、字段名和请求体长度。
4. 服务端实际收到的字段结构与客户端发送前记录是否一致。
5. 服务端验证了哪些数据，验证结果和失败原因是什么。
6. 客户端如何解析响应，以及响应如何影响业务状态。

### 9.2 客户端事件

建议在自有 DEMO 的网络客户端层记录：

- requestId / traceId。
- HTTP method、host、path template（不记录 URL 中的秘密参数）。
- 请求字段名、类型、长度和来源事件。
- JSON/Protobuf 等序列化格式及版本。
- TLS/连接错误类别、HTTP 状态码和耗时。
- 响应字段名、类型、解析结果和错误类别。

不记录 Authorization、Cookie、访问令牌、私钥或个人数据明文。

### 9.3 自有服务端事件

测试后端记录：

- 接收时间、requestId、traceId。
- 测试客户端版本和 DEMO build ID。
- 服务端实际收到的字段名、类型和长度。
- 服务端验证步骤、规则版本和结果码。
- 请求与响应的关联标识。
- 服务端日志完整性校验值。

服务端只返回测试环境真实计算的结果。客户端观测层不修改响应、不伪造验证通过状态。

### 9.4 请求/响应差异分析

关联引擎应识别：

- 客户端记录有字段、服务端未收到。
- 服务端收到字段但类型/编码与预期不同。
- 字段来源事件缺失。
- 客户端解析失败或忽略了服务端错误。
- 请求重试、并发请求和响应乱序。
- 同一 requestId 被重复使用。
- 本地业务状态与服务端验证状态不一致。

---

## 10. DEMO Lab 与可复现实验规范

### 10.1 原件与工作副本

每个实验必须：

1. 保存原始 APK/文件，不直接修改原件。
2. 计算原始 SHA-256。
3. 创建工作副本并记录来源、时间和复制方式。
4. 记录包名、版本、签名证书指纹、ABI 和目标 API。
5. 记录测试前状态和设备快照。
6. 所有补丁/配置变更都要有差异记录。
7. 测试后保留日志、命令、退出码和真实输出。
8. 提供恢复步骤并验证恢复后的哈希或安装状态。

### 10.2 DEMO 注册清单

每个 DEMO 应包含：

- DEMO ID、用途、授权说明和维护者。
- 原始文件 SHA-256。
- 源码提交 SHA。
- APK packageName/versionCode。
- 签名证书指纹。
- 目标 Android API/ABI。
- 预期行为和不变量。
- 测试命令、测试数据和预期输出。
- 原始日志路径。
- 清理和恢复步骤。

### 10.3 结果状态

统一采用：

| 状态 | 定义 |
|---|---|
| 待验证 | 尚未登记或尚未运行，不能宣称完成 |
| 已验证 | 命令、环境、真实输出和证据均完整 |
| 部分完成 | 部分检查通过，剩余项明确列出 |
| 工具缺失 | 缺少设备、SDK、抓包或分析工具 |
| 分析失败 | 源码/日志不足或无法建立可信结论 |
| 运行失败 | 实验已执行，但应用/工具发生运行错误 |
| 不适用 | 该测试不适用于当前平台或授权范围 |

测试报告不得把“未发现问题”自动等同于“没有问题”。

### 10.4 测试矩阵

至少覆盖：

- Android API Level：按项目实际 minSdk/targetSdk 和设备可用范围选择。
- ABI：arm64-v8a、armeabi-v7a；其他 ABI 只有实际支持后才加入。
- APK 方案：v1、v2、v3、v4 及组合签名。
- APK 类型：单 APK、split APK、含 ZIP64/大文件/畸形结构的测试样本。
- 文件状态：完整、截断、偏移异常、读取中断、并发替换。
- 网络状态：成功、超时、断网、HTTP 错误、响应格式错误、重试、重复响应。
- 应用状态：冷启动、热启动、进程重建、后台恢复。
- 结果：每项测试都绑定独立 DEMO build 和证据包。

---

## 11. 安全、隐私与供应链

### 11.1 数据最小化

- 默认不采集用户个人数据。
- 不保存认证令牌、Cookie、密码、私钥和会话密钥。
- 网络日志只保留字段结构、长度、脱敏值和测试关联 ID。
- 设备标识使用脱敏或实验室生成的 ID。
- 原始证据设置访问控制、保留期限和删除流程。

### 11.2 工具与依赖

- 锁定 Gradle、AGP、Kotlin、NDK 和第三方依赖版本。
- 生成依赖清单和 SBOM。
- 检查 Native 预编译库来源、许可证、ABI 和哈希。
- CI 执行依赖漏洞扫描、静态分析和许可证检查。
- 不在仓库提交真实生产凭证、私钥或可复用访问令牌。
- 对 `fake.jks` 等测试密钥明确标记为非生产材料；如存在真实密钥风险，应轮换并从历史发布策略中处理。

### 11.3 威胁模型

需要保护：

- 测试 APK 和证据的完整性。
- 采集日志的真实性和可追溯性。
- 服务端测试数据的隔离。
- 设备和用户数据隐私。
- 分析工具自身不改变被测对象的关键行为。

需要识别的风险：

- 恶意 APK 触发解析器越界或资源耗尽。
- 日志字段注入、伪造时间戳和关联 ID。
- 被测进程崩溃导致证据不完整。
- 不同层使用不同 APK 文件版本。
- 网络日志误采集秘密数据。
- 设备环境差异造成不可复现结论。

---

## 12. 构建、工程质量与 CI

### 12.1 Gradle 模块建议

建议按实际迁移节奏逐步形成：

```text
:app
:demo-lab
:host
:killerx:signature-model
:killerx:apk-structure
:killerx:apk-verification
:killerx:framework-observer
:killerx:crypto-observer
:killerx:native-diagnostics
:killerx:network-observer
:killerx:test-backend-contract
:killerx:correlation-engine
:killerx:evidence-store
:killerx:test-harness
:killerx:reporting
```

说明：

- `:app` 仅负责 DEMO UI 和结果展示。
- `:host` 负责设备连接和测试编排，不持有签名分析核心逻辑。
- `:apk-structure` 应尽可能成为 JVM 单元测试可独立运行的模块。
- `:native-diagnostics` 仅保留诊断和安全解析所需 Native 代码。
- `:test-backend-contract` 只定义自有 DEMO 的请求/响应契约；服务端实现可独立部署。

### 12.2 CI 检查

每次 PR 至少执行：

1. Gradle 配置与依赖解析。
2. Kotlin 编译与 lint。
3. JVM 单元测试。
4. APK 解析器边界测试和 fuzz smoke tests。
5. Native 编译、静态分析和 sanitizer 可用性检查。
6. DEMO APK 构建。
7. 产物 SHA-256 生成。
8. 依赖与许可证扫描。
9. 文档链接和架构图检查。

设备测试作为独立工作流执行，报告必须包含设备/API/ABI 信息。CI 不应把未执行的设备测试显示为通过。

### 12.3 质量门槛

- 核心解析器对所有输入长度和偏移都有边界保护。
- 错误状态可区分，不以空值或默认值掩盖失败。
- 关键模块有单元测试和负向测试。
- 解析结果与可信验证工具交叉比对。
- 事件 schema 有版本控制和兼容测试。
- 测试报告可从证据包重新生成。
- 默认分析路径无全局进程修改副作用。

---

## 13. 分阶段实施路线

### P0 — 基线与风险隔离

交付：

- 仓库文件清单、模块依赖图和组件职责表。
- 现有功能风险登记表。
- 关键类调用关系与初始化顺序。
- 构建基线、测试基线和当前已知问题清单。
- 现有运行时修改/规避组件隔离、停用或移除方案。

验收：

- 每个现有组件都有用途、输入、输出、生命周期、风险和去留结论。
- 分析模式与历史修改模式在构建和运行入口上明确隔离。
- 不宣称未运行的 DEMO 或设备验证已完成。

### P1 — 领域模型与证据协议

交付：

- `signature-model`。
- 统一错误码和验证状态。
- 事件 schema v1。
- 证据包目录规范和哈希清单。
- JSON 序列化兼容测试。

验收：

- 所有层可以生成统一事件。
- 事件可按 traceId 关联。
- schema 变更有版本策略。

### P2 — APK 结构解析器

交付：

- EOCD、Central Directory、ZIP64 和 Signing Block 只读解析。
- v1/v2/v3/v4 元数据识别。
- 有界流式摘要组件。
- 恶意输入测试集和 fuzz harness。
- 与 `apksigner` 的差异报告。

验收：

- 正常 APK 结构解析正确。
- 畸形 APK 不崩溃、不越界、不无界分配。
- 摘要算法、输入范围和结果状态均可追溯。
- 解析成功不被误报为签名验证成功。

### P3 — Framework 与 Crypto 观测

交付：

- 自有 DEMO 的显式观测接口。
- PackageManager/SigningInfo 查询事件。
- 证书与摘要操作事件。
- Android API Level 行为差异报告。

验收：

- 事件记录不修改 API 返回值。
- 多签名、签名轮换、split APK 和权限异常均有测试。
- 结果能与系统工具输出对照。

### P4 — Native/JNI 诊断

交付：

- JNI 边界检查。
- 文件 I/O 与资源生命周期诊断。
- Native 崩溃和错误码归档。
- ABI 编译矩阵。
- Sanitizer/fuzz 测试配置。

验收：

- 不存在已知越界和资源泄漏问题。
- 所有不支持 ABI 明确报告。
- Native 与 Kotlin 解析结果可交叉验证。

### P5 — 网络数据血缘与自有后端

交付：

- DEMO 网络事件协议。
- requestId/traceId 贯穿客户端和服务端。
- 请求字段来源追踪。
- 服务端收到的数据与客户端发送记录差异报告。
- 响应解析和业务状态关联。

验收：

- 请求、服务端接收、服务端验证、响应解析可完整关联。
- 不记录敏感字段明文。
- 错误、重试、乱序和重复请求均可识别。
- 不修改第三方请求或响应。

### P6 — 集成、测试矩阵与文档

交付：

- 统一 Test Harness。
- 设备/API/ABI/签名方案测试矩阵。
- 一键生成证据包和 Markdown 报告。
- README 架构说明、模块文档和 DEMO 使用规范。
- 发布检查清单。

验收：

- 关键测试可在干净环境重复运行。
- 所有结论都有证据引用或明确的待验证状态。
- CI 和设备测试状态互不混淆。

---

## 14. 风险清单与优先级

| 优先级 | 风险 | 影响 | 处理方向 |
|---|---|---|---|
| P0 | 观测与修改逻辑混在一起 | 数据失真，结论不可信 | 先隔离运行时修改组件 |
| P0 | 把 Adler32 当成 APK 签名验证 | 研究结论错误 | 语义拆分并建立交叉验证 |
| P0 | Native 读取边界/短读问题 | 崩溃、越界、错误数据 | 精确 I/O、边界检查、fuzz |
| P1 | EOCD/ZIP64/Signing Block 解析不完整 | 漏检或错误解析 | 完整结构解析和负向测试 |
| P1 | 初始化结果缺少逐项状态 | 假成功、难排障 | 结构化生命周期状态 |
| P1 | 网络字段缺少数据血缘 | 无法解释服务端结果 | trace/span 和字段来源 |
| P1 | 日志包含敏感数据 | 隐私和凭证泄露 | 字段白名单与脱敏 |
| P2 | Android 版本/ABI 差异 | 兼容性问题 | 矩阵测试和明确支持范围 |
| P2 | 依赖/预编译库来源不清 | 供应链风险 | SBOM、哈希和许可证审计 |
| P2 | 历史设备结果无法复现 | 证据可信度不足 | 归档环境与原始输出 |

---

## 15. 文档与目录规划

建议后续文档组织：

```text
docs/
├── UPGRADE_PLAN.md                 # 本文：总体升级计划
├── architecture/
│   ├── overview.md                 # 分层架构与依赖方向
│   ├── event-schema.md             # 事件模型与版本策略
│   ├── data-lineage.md             # 网络字段与跨层数据血缘
│   └── evidence-format.md          # 证据包规范
├── apk/
│   ├── zip-and-eocd.md             # ZIP/EOCD/ZIP64
│   ├── signing-block.md            # APK Signing Block
│   ├── signature-schemes.md        # v1/v2/v3/v4
│   └── parser-security.md          # 解析器安全与 fuzz
├── android/
│   ├── framework-observation.md
│   ├── crypto-observation.md
│   └── native-diagnostics.md
├── network/
│   ├── client-observation.md
│   └── demo-backend-contract.md
├── testing/
│   ├── demo-registration.md
│   ├── device-matrix.md
│   └── result-status.md
└── audit/
    ├── current-code-inventory.md
    └── risk-register.md
```

本文先作为总计划；子文档应随着对应模块实现和验证逐步建立，不应在实现前写成已完成说明。

---

## 16. 当前任务清单

### 需要先做

- [ ] 固定当前 main 分支基线 commit 和构建环境。
- [ ] 完成 `killerx` 所有 Kotlin/C/C++ 源文件的逐文件审计。
- [ ] 画出 `SignatureKillerX.install` 初始化调用图。
- [ ] 为每个组件标记只读观测、测试夹具、运行时修改或规避类别。
- [ ] 隔离并评估不符合本计划边界的组件。
- [ ] 收集 `17Pw`、`17Pv`、`16dY`、`18jR`、`16dV` 和 `17Px.LIZ()` 调用点。
- [ ] 登记自有 DEMO 的原始 APK 哈希、构建信息和预期行为。
- [ ] 建立统一事件模型和证据包格式。

### 后续再做

- [ ] 实现只读 APK 结构解析器。
- [ ] 建立与 `apksigner` 的差异测试。
- [ ] 建立 Framework/Crypto 显式观测接口。
- [ ] 建立 Native/JNI 诊断测试。
- [ ] 建立自有后端的请求/响应关联。
- [ ] 完成设备/API/ABI 测试矩阵。
- [ ] 更新 README、STUDY 和模块文档。

---

## 17. 当前结论

1. 当前项目已有 Android、Kotlin、Native、Host 和 DEMO 基础，但模块职责耦合，不能直接把现有 `killerx` 视为可靠的通用签名分析引擎。
2. `17Px.java` 展示的是 APK 结构定位与自定义 Adler32 完整性计算路径；它本身不足以证明目标应用完成了 APK 数字签名验证。
3. 下一阶段的核心不是继续叠加拦截能力，而是先建立只读事实采集、统一事件模型、证据链和可重复 DEMO。
4. Framework、Crypto、APK 结构、Native、Network 和 Server 结果必须分层记录，再通过 trace/span 与字段血缘关联。
5. 所有动态结论必须绑定样本哈希、设备环境、工具版本、命令和原始输出。
6. 在缺少 `17Pw`、`17Pv`、`16dY` 及上层调用链之前，对目标 APK 自定义校验算法的完整语义只能标记为部分完成。
7. 本计划不把第三方签名伪造、反检测或服务端结果篡改纳入升级目标；研究重点限定在授权分析、可观测性、解析正确性和自有 DEMO 的端到端验证。

---

## 18. 参考资料与基线来源

- 仓库 README：当前实现说明、已知限制、历史测试叙述和设备材料。
- 仓库 STUDY：研究背景、历史架构、APK 签名方案概览和技术参考。
- 当前 main 分支目录树：用于确认模块和源码文件的存在性。
- 用户此前提供的反编译文件 `17Px.java`：用于本计划第 3 节的静态分析。
- Android 官方 APK Signature Scheme 文档：用于后续校验 v2/v3/v4 结构与验证语义。
- Android SDK Build Tools `apksigner`：作为 APK 签名验证交叉参照。

**基线限制：** 本文根据已读取的仓库文档、目录树、此前提供的 `17Px.java` 和已知源码片段编写；并不代表已经完成仓库所有源码的逐行审计、设备运行或 DEMO 验证。实施过程中应持续更新本文的状态、证据引用和任务勾选。
