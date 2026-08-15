# LinguaLive 识别到翻译链路优化方案

版本：0.1（评审方案）
日期：2026-08-14
状态：待实施，本文档不代表代码已经修改

## 1. 目标

在不重写现有 ASR、翻译引擎和悬浮窗架构的前提下，解决三个直接影响体验的问题：

1. 完整句子被按 20 个字符切碎，导致翻译语义断裂。
2. 翻译速度低于播放速度时，稳定队列无限追赶，延迟持续增长。
3. 多语言模型的能力没有完整进入运行时校验，错误的模型组合会启动后才暴露错误结果。

第二阶段再解决用户主动停止时最后一句字幕丢失的问题。

## 2. 当前链路

```text
麦克风/内部音频
        |
        v
AudioRecord
        |
        v
VAD 或在线 ASR endpoint
        |
        v
滑窗识别 / StreamingTranscriptAssembler
        |
        +--> partial hypothesis ------> 可替换翻译草稿
        |
        +--> stable prefix ------------> SemanticTranslationBuffer
                                             |
                                             v
                                      TranslationRequestQueue
                                             |
                                             v
                                Marian / HY-MT / Bergamot
                                             |
                                             v
                                   committed + draft 字幕历史
```

现有的 generation、request ID、稳定结果优先和旧结果闸门应继续保留。它们已经解决了异步结果覆盖新字幕的问题，不应在本阶段重写。

## 3. 主要问题

### 3.1 模型能力与运行时脱节

模型目录已经声明了模型的 `languages`、`sourceLanguage` 和 `targetLanguage`，但运行时主要依赖 Activity 中的固定语言数组。ASR 模型和翻译模型之间也没有完整兼容性检查。

典型错误组合是：日语专用 ASR 与韩语输入配置一起启动，应用不报错，但识别结果不可用。

### 3.2 非 Marian 模型使用 20 字符硬切

当前只有 Marian 使用语义缓冲；HY-MT 和 Bergamot 的稳定输入会在请求队列中按 20 字符切分。一个完整对白因此可能变成多个缺乏上下文的翻译请求。

HY-MT 的 GGUF 运行时允许更长的输入，20 字符不是模型限制，而是当前调度策略造成的限制。

### 3.3 稳定队列的上限只是提示，不是真正上限

队列超过请求数或字符数阈值时只设置 `overloaded` 标志，仍会继续加入 stable 请求。长时间运行时，字幕会越来越落后于视频。

实时字幕应优先保证新鲜度。完整原文历史与实时译文队列应是两个不同的职责。

### 3.4 声学停顿不等于语义句尾

600ms 静音或在线模型 endpoint 代表声音暂时停止，不一定代表句子语义完成。当前流程可能因为短暂停顿自动补句号并立即结束翻译上下文。

### 3.5 Unicode 规则不完整

草稿资格和文本拼接主要针对 ASCII 与中日韩字符。俄语、阿拉伯语、泰语等模型虽然在目录中声明支持，但可能无法及时触发草稿，或在片段拼接时缺少空格。

## 4. 第一阶段：运行时正确性与有界调度

第一阶段拆成两个可以独立回滚的小提交。

### 4.1 提交 A：能力校验和统一语义批处理

#### 4.1.1 传递模型能力

在启动服务的 Intent 中增加模型的 `languages` 信息。Activity 只负责显示和传递，Service 必须再次校验，不能只信任 UI 状态。

兼容规则：

- 固定 `sourceLanguage` / `targetLanguage` 优先使用固定方向。
- `languages` 非空时，显式输入语言必须在能力列表中。
- `auto` 只对声明 `auto`、`multi` 或 `multilingual` 的模型放行。
- 自定义模型未声明 `languages` 时沿用旧行为，避免破坏已有导入模型。
- 暂不做逐句自动语种检测，也不在本阶段扩展全部语言 UI。

涉及文件：

- `MainActivity.java`
- `SubtitleOverlayService.java`
- `TranslationModelCompatibility.java`
- `ModelRepository.java`（如需补充能力字段）

#### 4.1.2 统一使用语义缓冲

所有翻译引擎复用 `SemanticTranslationBuffer`，不再让 HY-MT 和 Bergamot 走 20 字符硬切路径。

初始参数：

| 模型 | stable 输入 | draft 输入 | 草稿策略 |
| --- | ---: | ---: | --- |
| Marian/OPUS-MT | 48 字符 | 32 字符 | 保留草稿 |
| HY-MT | 48 字符 | 不启用 | 只翻译稳定文本 |
| Bergamot | 48 字符 | 32 字符 | 保留草稿 |

分段优先级保持现有实现：

1. 句号、问号、感叹号等终止标点。
2. 逗号、分号、冒号或空格边界。
3. 达到字符上限时的安全切分。

HY-MT 若在同一音频上的 48 字符测试使端到端 P95 增加超过 15%，单独降为 32 字符；不恢复 20 字符硬切。

#### 4.1.3 增加稳定文本等待上限

已稳定但没有自然 endpoint 的文本，不应无限等待。建议增加一个 1.2 秒的稳定文本 drain：

- 有自然标点时立即提交。
- stable pending 文本连续 1.2 秒没有增长，且达到最低信息量时提交。
- 该提交使用 `stable=true, endpoint=false`，不能伪造句号。
- 这只是“等待上限”，不是语义断句判断。

最低信息量可以使用通用规则：

- 无空格文字至少 14 个 Unicode code point。
- 有空格文字至少 5 个词。

这样不需要日语专用词尾表，也不需要增加新的 ASR 事件类型。

#### 4.1.4 修复翻译路径的 Unicode 处理

只修复翻译策略，不重写 ASR 的重叠对齐算法：

- 草稿资格按 Unicode code point 和 `Character.isLetterOrDigit` 统计。
- 分段和截断至少保证不拆代理对。
- 识别 Unicode 空白、阿拉伯问号、danda 和常见 Unicode 终止标点。
- 拼接空格不再限制为 ASCII 两侧字符。
- 暂不实现完整 grapheme cluster 算法。

涉及文件：

- `StreamingTranslationPolicy.java`
- `SemanticTranslationBuffer.java`
- `TranslationRequestQueue.java`
- 可选的小型 `UnicodeText.java`

### 4.2 提交 B：真正有界的实时队列

建议默认限制：

- active 请求不动。
- stable pending 最多保留最新 2 条，或约 96 个字符。
- stable 请求等待超过 3 秒时淘汰最旧请求。
- 翻译积压时清空 draft。
- 记录跳过计数，并显示“翻译落后，已跳过 N 条旧字幕”。
- `acceptedKeys` 只保留最近 256 个事件。
- `consumedRecognitionEvents` 后续改为 session + sequence 高水位，避免长时间 Set 增长。

淘汰只针对尚未开始执行的 stable 请求，active 请求不能被删除。正常负载下不应发生跳过；只有翻译明显低于实时速度时才触发。

涉及文件：

- `TranslationRequestQueue.java`
- `SubtitleOverlayService.java`
- 对应队列单元测试

## 5. 第二阶段：主动停止时优雅排空

此阶段只处理用户主动点击停止，不影响错误、权限撤销、隐藏悬浮窗和进程销毁的立即中止路径。

停止流程：

1. 立即停止录音输入。
2. 保留当前 ASR 和翻译 generation。
3. 将当前活动音频或在线流的最终结果作为 `EndpointReason.STOP` 提交。
4. 冲刷已稳定文本和最后尾句，但不因为 STOP 自动补句号。
5. 翻译最多排空 2–5 秒。
6. 完成或超时后关闭模型和服务。

在线 Zipformer 需要增加 `finishInput()`，调用 `inputFinished()` 并读取最终结果。离线识别需要把当前活动 PCM 作为 STOP 窗口送入已有 inference queue。

涉及文件：

- `RealtimeRecognitionController.java`
- `StreamingSpeechRecognitionEngine.java`
- `OnlineZipformerEngine.java`
- `SubtitleOverlayService.java`
- `EndpointReason.java`

## 6. 暂不实施

以下内容明确推迟，避免过度设计：

- 不把 12 秒物理上限直接降到 6–8 秒。
- 不新增完整的 `audioEndpoint/semanticBoundary` 事件状态机。
- 不增加日语 `です/ます/けど/ので` 等语言专用句尾规则。
- 不引入标点模型、神经断句器或 LLM 断句。
- 不做 Marian 正式请求抢占草稿的 native 取消状态机。
- 不做动态 EWMA 调度器或按设备实时学习参数。
- 不做磁盘无损翻译队列。
- 不重写 `StreamingTranscriptAssembler` 的完整 Unicode/grapheme 对齐算法。
- 不一次开放 HY-MT 清单中声明的全部目标语言 UI。
- 不更换 ASR 模型作为首要优化手段。

## 7. 测试与验收

### 7.1 单元测试

- 多语言模型显式语言允许/拒绝。
- `auto`、空能力列表和区域语言标签。
- HY-MT/Bergamot 的 19、20、21、47、48、49 字符切分。
- endpoint 后的新请求不会并入上一条 endpoint 请求。
- 队列超过上限时只保留最新请求，FIFO 和跳过计数正确。
- 法语重音、俄语、阿拉伯语、泰语和 emoji 不被错误拆分。
- `SILENCE`、`MODEL`、`STOP`、`MAX_DURATION` 的冲刷和标点矩阵。
- STOP 事件只提交一次，稳定前缀不重复。

### 7.2 设备验证

使用同一测试 MP3，各运行 60 秒，分别测试 Marian、HY-MT 和 Bergamot：

- 翻译请求数相对 20 字符策略下降约 40–60%。
- 正常负载下 stable queue 不发生跳过。
- 慢负载下队列保持上限，不输出十几秒前的字幕。
- 稳定文本到正式译文 P50 小于 2.2 秒。
- stable queue P95 小于 500ms，或明确记录模型本身造成的超标。
- 重复和漏译为 0。

另外做一次说话中途点击停止测试，验证最后一句在 1–5 秒内完成或明确超时退出。

## 8. 回滚边界

每个阶段都应独立提交：

- 能力校验、统一批处理和 Unicode 修复可以单独回滚。
- 有界队列可以单独回滚到原有无损队列，但必须保留日志。
- 优雅停止只影响主动停止路径，不应改变识别失败和服务销毁路径。

本方案不改变模型文件、下载源、模型目录结构或远程扩展协议。
