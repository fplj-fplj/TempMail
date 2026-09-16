# TempMail

[cloudflare_temp_email](https://github.com/dreamhunter2333/cloudflare_temp_email) 的非官方 Android 客户端。

原生 Kotlin + Jetpack Compose 编写，把你自己部署的临时邮箱变成三件事：

1. **个人收件** —— 一键生成随机邮箱，实时追踪收件，自动提取验证码并可一键复制。
2. **多邮箱管理** —— 保存多个邮箱、随时切换，凭证与缓存持久化。
3. **管理员控制台** —— 面向部署者：全站概览、邮箱管理、全站邮件浏览、用户管理。

API 地址在应用内填写，**不写死任何服务器**。

## 当前状态

| 项 | 状态 |
|---|---|
| CI 编译（`assembleRelease` / `assembleDebug`） | **通过** |
| 单元测试（90 个，纯 JVM） | **通过** |
| Release APK 签名 | **已签名并由 `apksigner` 验证** |
| 真机连通性 / 实际收发 | **未验证** —— 见下方「已知限制」 |

仓库：<https://github.com/fplj-fplj/TempMail>（私有）。
在 **Actions → Build APK** 的最近一次成功运行里下载 `TempMail-release-apk` 即可安装。

> README 里凡是标为「已核实」的接口行为，都来自阅读上游 Worker 源码（worker `v1.11.1`/`main`），
> 而不是猜测。但**这台开发机没有 JDK 与 Android SDK**，本机无法编译、安装或运行该应用，
> 因此「能编译」是 CI 证明的，「能连上你的部署」尚未被任何人验证过。

---

## 目录

- [功能](#功能)
- [获取 APK](#获取-apk)
- [本地构建](#本地构建)
- [首次使用](#首次使用)
- [验收清单](#验收清单)
- [签名说明](#签名说明)
- [架构与实现要点](#架构与实现要点)
- [故障排查](#故障排查)
- [已知限制](#已知限制)
- [不做的事](#不做的事)

---

## 功能

### 收件（核心）

- **一键生成随机邮箱**：请求里**不带 `name` 字段**，由服务器 `generateRandomName()` 生成 `[0-9a-z]` 随机名（长度受 `MIN_ADDRESS_LEN`/`MAX_ADDRESS_LEN` 约束）。返回的 `address` 一律按服务器结果保存，不自行拼装。
- **实时收件追踪**：以前台轮询实现，间隔可选 10/30/60/120/300 秒或关闭（默认 30 秒），`ON_START` 立即刷新一次，退到后台即停止。**不使用后台服务，不申请通知权限。**
- **增量同步**：以**单调递增的数值邮件 `id`** 为游标（绝不用时间戳）。稳定状态下一次轮询只需 1 个请求：翻页直到出现 `id <= 已见最大 id` 为止。三层去重（服务端 `id` 过滤 + 页内 `Set` + 与缓存按 id 归并）。
- **验证码提取**：优先采用服务端 AI 结果（`metadata.ai_extract`），其次中/英文关键词正则，最后是「关键词命中后取首个含数字的候选」。列表行直接显示验证码，**点一下即复制**，无需打开邮件。
- **HTML 正文渲染**：WebView 渲染，但**禁用 JavaScript、禁用文件/内容访问、阻断一切网络加载**，并在送入前剥离 `<script>/<iframe>/<object>/<embed>`、`on*` 事件属性与 `javascript:` URL。远程图片（追踪像素）被替换为占位符，避免「已读回执」泄漏。

### 多邮箱管理

- 新建（随机名 / 自定义名 / 选域名 / 随机二级域名，视服务器能力显示）、导入（粘贴 JWT 或 邮箱+密码）、切换、重命名般查看、删除（**仅本机移除** 或 **服务器删除**，两者明确区分）。
- 每个邮箱的 JWT、地址密码哈希、创建时间与所属 API 地址独立保存；同一地址在不同部署上视为不同账号。
- 导入前用 `/open_api/credential_login` + `/api/settings` 双重校验，凭证无效会明确报错而不是留下一个永远收不到信的邮箱。
- 邮件缓存按邮箱隔离，上限 120 封，离线可看。

### 管理控制台（Tier A / B / C）

填入管理员密码后底部出现「管理」标签页。

| 分区 | 能力 |
|---|---|
| **概览** | 邮件总数、邮箱总数、7/30 天活跃邮箱、用户总数、已发送邮件；服务器版本 |
| **邮箱** | 全站邮箱列表：**搜索**、**六种排序**（`id`/`name`/`created_at`/`updated_at`/`mail_count`/`send_count`，点同一项切换升降序）、翻页加载；**接管**（签发 JWT 并保存为可跟踪邮箱）、清空收件箱、重置地址密码、**删除（级联删除全部邮件，不可恢复）**；管理员新建邮箱 |
| **邮件** | 全站邮件流（可按收件地址过滤）、**无主邮件**、查看原始 MIME 解析后的正文、删除任意邮件 |
| **用户** | 用户列表与搜索、创建用户、重置密码、设置/清除角色、删除用户、查看用户绑定的邮箱并接管 |

危险操作（删邮箱 / 清空收件箱 / 删用户 / 删邮件）都有二次确认，并写明不可恢复。

---

## 获取 APK

仓库已经建好并推送完毕，日常只需从 CI 取产物。

### 下载已构建的 APK

1. 打开 <https://github.com/fplj-fplj/TempMail/actions>
2. 进入最近一次成功的 **Build APK** 运行
3. 在页面底部 **Artifacts** 下载 `TempMail-release-apk`（签名版，推荐）

### 重新触发构建

```bash
# 推送到 main 会自动触发
git add -A && git commit -m "..." && git push origin main

# 也可以在网页上手动触发：Actions → Build APK → Run workflow
```

打标签会额外创建 GitHub Release 并把 APK 附上去：

```bash
git tag v1.0.0 && git push origin v1.0.0
```

### CI 做了什么

`.github/workflows/android.yml` 按顺序执行，任一步失败即停止：

1. `node .tools/check-structure.js` —— 结构自检（**不阻塞构建**，`continue-on-error`）
2. `./gradlew test` —— 90 个纯 JVM 单测
3. 生成或复用签名密钥库，并提交回仓库
4. `./gradlew assembleRelease assembleDebug`
5. `apksigner verify --print-certs` —— 确认 release APK 真的签过名
6. 上传两个 APK 产物；若是 tag 则创建 Release

### 安装

把 APK 传到手机安装即可。首次安装需在系统设置里允许「安装未知来源应用」。

- `TempMail-*-release.apk` —— 正式版，包名 `com.tempmail.app`，签名稳定，可覆盖升级。
- `TempMail-*-debug.apk` —— 调试版，包名 `com.tempmail.app.debug`，可与正式版共存。

### 关于从零重建仓库

如果要在别的账号下重建，命令如下。注意 workflow 只在 `main` 分支上触发：

```bash
git init -b main
git add .
git commit -m "feat: TempMail android client"
gh repo create TempMail --private --source=. --remote=origin --push
```

> 若默认分支不是 `main`，把 `.github/workflows/android.yml` 的 `on.push.branches` 改成对应名字，
> 或执行 `git branch -M main` 后重新推送。

---

## 本地构建

需要 **JDK 17** 与 **Android SDK（compileSdk 34 + build-tools 34.0.0）**。

> 本机现已装好这套工具链（JDK：`D:\android-toolchain\jdk17`，SDK：`D:\android-toolchain\sdk`），
> 下面的命令**都已在本机实际执行通过**。此前「无法本地编译、只能靠 CI」的说明已不适用。
> `local.properties` 指向该 SDK，已被 gitignore，不会进仓库。

```bash
# 单元测试（纯 JVM，不需要设备）
./gradlew test

# 构建（没有密钥库时 release 会跳过签名，不会报错）
./gradlew assembleDebug
./gradlew assembleRelease
```

若 `./gradlew` 因下载不到 Gradle 发行包而失败，可直接用本机缓存的那一份：

```bash
"%USERPROFILE%\.gradle\wrapper\dists\gradle-8.7-bin\*\gradle-8.7\bin\gradle.bat" test
```

产物位置：

- `app/build/outputs/apk/release/app-release.apk`
- `app/build/outputs/apk/debug/app-debug.apk`

用 Android Studio 打开仓库根目录也可以直接构建（`gradle/wrapper` 已固定 Gradle 8.7）。

### 为什么测试里有一个自写的 HTTP 服务器

`app/src/test/.../ApiClientHttpTest.kt` 用裸 `ServerSocket` 起了一个极小的 HTTP 服务器，
端到端验证 `ApiClient` 对各种响应的处理。「API 地址填错会怎样表现」这类问题只靠读代码判断不出来，
必须真的发一次请求才能观察到 —— 上一轮的真实故障就是这种。

这里没有用 `com.sun.net.httpserver`：Android 单元测试编译会遮蔽 JDK 平台类，它不可用。

### 结构自检脚本

CI 编译之前会跑一个轻量的结构检查，用来兜住「手写补丁漏了一个括号、写坏了字符串、注释没闭合」这类低级错误：

```bash
node .tools/check-structure.js
```

它检查：分隔符配对（正确处理注释、字符字面量、`$name` / `${...}` 模板、三引号原始字符串、中文里的撇号）、
**每个文件末尾的块注释嵌套深度必须为 0**、参数列表内不得出现块注释、UTF-8 BOM、GBK 乱码、XML 闭合、workflow 关键步骤。

这两条注释规则不是凑数：开发期间「注释里写了 `/open_api/*`，Kotlin 块注释会嵌套，导致注释永不闭合」
这一个字符就产生了约 80 个无关的 `Unresolved reference` 报错，而当时那版检查器**忽略注释内容，在坏掉的代码树上报了 PASS**。
现在这两条规则都用注入探针验证过能抓到对应缺陷。

> 该脚本不是编译器，**不能替代 `./gradlew assembleRelease`**。

### 构建期可选变量

| 环境变量 | 默认值 | 说明 |
|---|---|---|
| `KEYSTORE_FILE` | `keystore/tempmail-release.keystore` | 签名密钥库路径 |
| `KEYSTORE_PASSWORD: [REDACTED]` | 密钥库口令 |
| `KEY_ALIAS` | `tempmail` | 别名 |
| `KEY_PASSWORD` | 同 `KEYSTORE_PASSWORD` | 私钥口令 |
| `DEFAULT_API_BASE_URL` | 空 | 预填设置页的 API 地址，省去首次手输 |
| `VERSION_CODE` / `VERSION_NAME` | `1` / `1.0.0` | 版本号 |

任一签名变量缺失时只是**不签名**，构建仍然成功 —— 克隆下来就能跑。

---

## 首次使用

1. **设置 → API 地址**：填你的部署地址，例如 `https://mail.example.com`（与网页版前端同源）。不填协议会按 `https://` 处理，尾部斜杠会自动去掉。
2. **站点密码**（可选）：仅当服务器配置了 `PASSWORDS` 环境变量时填写。它会作为 `x-custom-auth` 发往除 `/open_api/*` 以外的所有请求。
3. **管理员密码**（可选）：对应服务器 `ADMIN_PASSWORDS`。填了之后底部会多出「管理」标签页。
4. 点 **保存并测试连接**。成功后会显示服务端版本、可用域名、名称长度限制，以及各项能力开关。

> 如果这里报 `站点密码可能不正确`，说明服务器要求站点密码但你没填或填错了。

5. 回到 **收件箱**，点 **生成随机邮箱**。
6. 把这个地址用在需要邮箱的地方，收到的邮件会自动出现，验证码直接显示在列表行上。

---

## 验收清单

已被 CI 证明的部分：**编译通过、90 个单测通过、release APK 已签名并通过 `apksigner` 校验**。
下面这些**都还没有人跑过** —— 需要你在真机上逐条验证：

- [ ] 从 Actions 下载 `TempMail-release-apk`，能正常安装到手机
- [ ] 设置页填 API 地址后「测试连接」成功，显示域名列表与服务端 `version`
- [ ] 收件箱点「生成随机邮箱」，数秒内出现形如 `xxxxxxxxxx@你的域名` 的地址
- [ ] 点击地址可复制，剪贴板内容正确
- [ ] 用该地址在别处注册/发信，应用在轮询间隔内自动出现新邮件（无需手动刷新）
- [ ] 邮件列表行直接显示验证码，点一下复制成功且有提示
- [ ] 邮件详情页 HTML 正文正常渲染；**线上邮件里的远程图片不显示**（这是有意的追踪像素拦截）
- [ ] 详情页可复制验证码 / 全文 / 发件地址
- [ ] 「邮箱」页可新建、导入（JWT 与邮箱密码两种方式都试一次）、切换、删除
- [ ] 杀掉进程重开，邮箱、凭证、历史收件与已读状态都还在
- [ ] 「重载」按钮可在增量游标异常时强制全量重取
- [ ] 填入管理员密码后出现「管理」标签页，概览页六项统计有数据
- [ ] 管理 → 邮箱：搜索与排序（切换升降序）生效，翻页正常
- [ ] 管理 → 邮箱 → 「接管」：该邮箱出现在收件箱标签页且能拉到邮件
- [ ] 管理 → 邮件：能按收件地址过滤，无主邮件标签页可切换
- [ ] 管理 → 用户：列表、创建、设置角色、重置密码可用
- [ ] 危险操作（删邮箱 / 清空收件箱 / 删用户）都有二次确认

> 特别注意前两条：**编译通过不等于能连上你的 Worker**。若你的部署启用了 Turnstile，
> 「生成随机邮箱」会被服务器拒绝，属预期行为，请走「导入/登录」。

---

## 签名说明

密钥库已经在仓库里：`keystore/tempmail-release.keystore`（由 CI 首次运行生成并提交回仓库，commit `8af35df`）。

- 别名 `tempmail`，签名口令已迁移到私密配置`（store 与 key 相同），RSA 2048，有效期 30 年。
- 生成步骤是幂等的：文件不存在才生成，存在时只做 `keytool -list` 校验后跳过，**绝不重新生成**，
  因此每次构建签名一致，可以覆盖安装升级。
- 若仓库开启了分支保护导致回写失败，workflow 只给警告不会失败，同时把密钥库作为
  `release-keystore` artifact 上传 —— 下载后手工提交到 `keystore/tempmail-release.keystore` 即可保持签名稳定。
- 仓库是私有的，口令等同仓库本身的安全级别。**若将来要公开此仓库，请先换掉这个密钥库。**
  换成自己的密钥库就替换该文件并同步修改 workflow 里的 `env`；但**换密钥库等于换签名，已安装的版本必须先卸载**。

### 为什么不把 JWT 加密存储

凭证（站点密码、管理员密码、各邮箱 JWT）保存在应用私有目录的独立 preference 文件中，且已排除出系统云备份与设备迁移（`android:allowBackup="false"` + `data_extraction_rules`）。

没有使用 `androidx.security:security-crypto`：它依赖硬件 Keystore，在部分机型/定制 ROM 上会抛异常，一旦失败会导致已保存的邮箱**无法恢复**。对这个应用而言，「凭证一定读得出来」比「静态加密」更重要，因此选择了一个明确、可预期的方案。

---

## 架构与实现要点

```
app/src/main/java/com/tempmail/app/
├─ data/
│  ├─ model/          线上 DTO（Gson，宽松反序列化）+ 本地模型
│  ├─ local/          AppPrefs / CredentialStore / MailCacheStore
│  ├─ remote/         ApiClient(OkHttp) / TempMailApi / AdminApi / ApiException
│  └─ repo/           MailboxRepository / AdminRepository
├─ mail/              MimeParser / CodeExtractor / HtmlSanitizer / MailSyncEngine
├─ ui/                AppRoot + inbox / mailbox / settings / admin / components
└─ util/              HtmlText
```

几个刻意的技术选择：

- **没有用 Navigation-Compose、Room、Retrofit、Hilt**。页面只有十来个，状态用 `mutableStateOf` 的页面栈、存储用 `SharedPreferences` + Gson、网络用 OkHttp 直连。少一层代码生成就少一处 CI 失败面。
- **服务端解析优先，本地解析兜底**。`/api/parsed_mails` 是较新加入的接口，老部署会 404；此时自动降级到 `/api/mails` + 本地 MIME 解析（支持 RFC 2047 编码字、quoted-printable、base64、GBK/GB2312 等常见中文编码、multipart 递归与附件元数据），并在界面上提示已切换。管理端的 `/admin/mails` 只给原始 MIME，走的也是这条解析路径。
- **错误原样显示**。后端错误体是**纯文本**（`Invalid address credential`、`Invalid limit`…），所以 `ApiException` 保留原始文本并展示给用户，而不是折叠成一句「请求失败」。
- **同一 401 在不同端点是不同含义**。`/open_api/settings` 的 401 是站点密码错，`/admin/*` 的 401 是管理员密码错，`/api/*` 的 401 是邮箱凭证失效。请求层用 `ApiStage` 记录来源，因此能提示到正确的字段。
- **密码哈希只在客户端做一次**，且在 `PasswordHash` 里集中实现：`/api/address_login`、`/api/address_change_password`、`/admin/address/:id/reset_password` 要求客户端传 `SHA-256(明文)` 小写 hex；而 `/open_api/admin_login`、`/open_api/site_login` 同样收哈希，**但 `x-admin-auth` 头要传明文**。这几种组合极易搞混，因此有单测钉住。

---

## 故障排查

| 现象 | 原因与处理 |
|---|---|
| `站点密码可能不正确` / `401 CustomAuthPasswordMsg` | 服务器配置了 `PASSWORDS`，需在设置里填写站点密码。该头对除 `/open_api/*` 外的所有路径都必需 |
| 提示「服务器返回的不是接口数据。请确认填的是 Worker/API 地址，而不是网页版前端页面地址」 | 这个地址返回了 HTML 而不是 JSON。**这里要填 API 地址**（`https://mail.你的域`），不要填网页版前端的地址/路径 |
| 提示「API 地址格式不正确」 | 地址没写全，例如只写了 `https://` 或含空格。请写成 `https://mail.example.com` 这样 |
| 提示「检查服务器时出错：某某Exception（无消息）」 | 这是应用内部的意外错误。请把括号里的**异常类名**发出来 —— 之前这里只会显示「未知错误」，无法定位 |
| `管理员密码不正确`（管理页） | 密码与 `ADMIN_PASSWORDS` 不符。注意登录接口用 **SHA-256** 校验、`x-admin-auth` 用**明文**，本项目已自动处理，无需你切换 |
| 管理页怎么都进不去，任意密码都提示错误 | 检查服务器是否设了 `DISABLE_ADMIN_PASSWORD_CHECK=true`；若设了，登录页会直接显示提示，留空点登录即可 |
| `Invalid address credential` | 邮箱 JWT 无效/不属于该部署。重新用「导入/登录」导入该邮箱；JWT 本身无过期时间，通常是地址被删或 `JWT_SECRET` 变了 |
| 创建邮箱返回 `人机验证检查失败` | 该部署启用了 Cloudflare Turnstile。应用无法自动过验证（不内嵌 WebView 过验证码），**请先在网页端创建邮箱，再用「导入/登录」把凭证导入** |
| 创建邮箱 403 `New address is disabled` | 服务器 `ENABLE_USER_CREATE_EMAIL=false`，只能用管理员接口创建（管理 → 邮箱 → 新建） |
| 创建邮箱 403 `anonymous` | 服务器 `DISABLE_ANONYMOUS_USER_CREATE_EMAIL=true`，需先在网页端注册账号 |
| `名称命中黑名单` | 服务端 `address_block_list` 命中，换一个名称，或直接用随机名 |
| `Invalid limit` / `Invalid offset` | 分页参数越界。本应用已限制在 1..100，若出现说明服务器版本差异，请反馈 |
| 收不到新邮件但服务器上确实有 | 点「重载」强制全量重取以重置增量游标；仍不行则检查轮询是否被关成「关闭」 |
| 邮件正文空白 | 该部署可能是老版本且邮件 MIME 异常。列表仍可看主题与发件人；可在详情页看「正文由本地解析 MIME 得到」标识 |
| 提示「该部署不支持服务端解析接口」 | `/api/parsed_mails` 返回 404，属正常降级，功能不受影响 |
| 连接失败 / 超时 | 检查地址是否需要 `https`、Worker 是否正常（浏览器打开 `你的地址/health_check` 应返回 `OK`）。明文 HTTP 已放行，本地 `wrangler dev` 可直接用 |
| 管理页删除邮箱后无法恢复 | 这是设计如此：`DELETE /admin/delete_address/:id` 会在一个事务里级联删除该邮箱的全部邮件、发件、发件人记录与用户绑定 |
| 覆盖安装失败（解析包错误） | 签名或包名变了。确认用的是 `release` 版本且密钥库未被替换；换过密钥库则需先卸载 |

### 开发/推送相关

| 现象 | 说明 |
|---|---|
| `git push` 报 `Failed to connect to github.com port 443` | 这台开发机上 `github.com:443` 不通（`api.github.com` 通）。可用 `.tools/push-via-api.js <owner/repo> <branch>` 走 GitHub API 提交；它按 blob 内容与文件模式计算差异，`--dry-run` 可先预览 |
| 本地 `git log` 与远端 SHA 不一致 | 用 API 推送时服务端会重建 commit（committer/日期不同），**树内容一致**。用 `git fetch origin && git reset --hard origin/main` 对齐 |
| `./gradlew` 报 `Permission denied`（Linux/macOS） | 若从 Windows 复制的仓库丢了可执行位：`git update-index --chmod=+x gradlew` |
| CI 在 `Set up Gradle` 步骤失败并提示 `unknown Gradle Wrapper JAR` | `gradle/wrapper/gradle-wrapper.jar` 必须是 Gradle 官方发布的那一个（sha256 前缀 `cb0da675`）。从发行包的 `lib/plugins/` 里取的副本校验不过 |

---

## 已知限制

- **无法自动通过 Cloudflare Turnstile**。这不是可以绕过的技术细节，而是设计边界：应用不内嵌 WebView 去做人机验证。部署开启了 Turnstile 时，请用「导入/登录」。应用会在创建按钮下方与设置页明确提示这一点。
- **附件不能下载**。服务端 `parsed_*` 接口只返回附件元数据（文件名/类型/大小），没有二进制；详情页会列出附件信息并说明当前版本不下载。
- **已读状态仅本地**。数据库有 `is_unread` 列，但该版本没有对外路由来更新它，且老版本没有这一列，因此已读标记只保存在本机。
- **轮询有下限**。最短 10 秒。请勿把间隔调到更短，服务端对 `/api/new_address` 等接口有 `RATE_LIMITER` 限流（触发会返回 `429`）。
- **收件不是推送**。应用退到后台即停止轮询，回到前台会立刻刷新一次，因此后台期间不会有提醒。

---

## 不做的事

以下是刻意排除的范围，不是遗漏：

- 用户侧**发信**与发件箱（需部署配置 Resend/SMTP）
- 后台常驻通知与前台服务
- 内嵌 WebView 完成 Turnstile 人机验证
- 运维配置类管理功能：定时清理策略、IP 黑名单、AI 提取设置、Webhook、OAuth2、worker 配置、DB 版本/初始化/迁移（管理端只做「概览 / 邮箱 / 邮件 / 用户」四个分区）
- 批量操作（上游并无 `/admin/bulk/*` 接口）
- 修改服务器端任何代码；本项目是纯客户端

---

## 许可

本项目为个人使用的非官方客户端。`cloudflare_temp_email` 本体为 MIT 许可，版权归其作者所有。
