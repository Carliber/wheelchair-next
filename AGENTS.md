# AGENTS.md — 轮椅Mod 重写树 (wheelchair-next 0.3.x，当前 0.3.0)

> **定位**：MC 1.7.10 + Forge 10.13.4.1614 作弊/便利向模组，从零重写树。旧树全量归档于 `../wheelchair-next-archive-20261024`（旧 AGENTS.md、测试套件、NEI 集成、AE2/Mekanism/UselessMod 参考源码都在那里，只读参考）。**Mac 本机未见该目录**（2026-11-25 查 `~/personal-project/`、`~/work/project/` 均无）；本树 `ref/` 只有 InfiniStack、InfiniStack-full、time-in-a-bottle 与兼容层清单。**个人项目：不写工作日志/周报**，知识沉淀在本文件。
> **版本控制 = git**（分支 main；AGENTS.md/README.md 已入库；build/、eclipse/、logs/、ref/、compat-libs/、screenshots/、*.log 被 .gitignore 排除；`.codegraph/` 索引、`.jdks/`（项目内 x86_64 JDK8）、`modpack-test/` 未入库）。

## 跑起来 / 构建

Windows（原流程）：
```powershell
cmd /c "gradlew.bat compileJava --offline --console=plain"   # 编译（判据=BUILD SUCCESSFUL）
cmd /c "gradlew.bat runClient --offline --console=plain"     # dev 客户端（首启约 90s 到主菜单）
```
Mac（**已打通，2026-11-30 实测**：compile ~4min 首建缓存；`~/.gradle`、`build/` 已存在，新机首跑仍需联网不能 `--offline`）：
```bash
JAVA_HOME=~/.sdkman/candidates/java/8.0.504+1-zulu ./gradlew compileJava --console=plain   # 编译；PATH 默认是 java 21
JAVA_HOME=$PWD/.jdks/jdk8u514-b01 ./gradlew runClient --console=plain                      # runClient 必须 x86_64 JDK（Rosetta）——LWJGL2 natives 无 arm64
```

- 编译报错是 GBK 乱码（Windows）：`> %TEMP%\wcerr.txt` 重定向后 `Get-Content -Encoding Default` 读
- **等待铁律：单次等待 ≤5 秒**，长任务 5 秒探测多轮；就绪判据=日志 `Sound engine started`
- JDK8：Windows=`scoop\apps\temurin8-jdk\current`（JAVA_HOME 已设），Mac=编译 sdkman `8.0.504+1-zulu` / runClient 项目 `.jdks/jdk8u514-b01`（x86_64，Rosetta）；`-source 1.6`：无钻石/多 catch/数字下划线（主树实测 0 钻石；build.gradle 未显式设 sourceCompatibility）
- 源码读写只用 read/edit/write 工具（PS5.1 Get/Set-Content 会毁中文编码）；新 .ps1 纯 ASCII
- 改兼容层源码（`src/compat/java/`）后：`node tools/build-compat.js` 重编译 → `node tools/gen-compat-config.js` 重生成注册表；缺依赖的文件进 `ref/compat-fail-list.txt`，对应 mod jar 放进 `compat-libs/` 重跑即编入
- 产物 `build/libs/WheelchairMod-<version>.jar`；dev 运行目录 `eclipse/`；调试桥：`eclipse/config/wheelchair_debug.enable` 开启后 HTTP `127.0.0.1:8123`（端点 /state /chat /join /useentity（发 C02 INTERACT 包=模拟右键实体走真服务端路径）/closegui /screenshot），配合 `/wheelchair bot`；**桥测铁律：`eclipse/options.txt` 必须 `pauseOnLostFocus:false`**（2026-12-04 实证：无窗口焦点时 1.7.10 自动弹暂停菜单，integrated server 停止处理包，桥发的命令全部无声卡死；关菜单也没用会自动弹回）

## 技术栈与结构

- ForgeGradle 1.2 (com.anatawa12 fork)、gradle wrapper 4.9；`libs/tinypinyin-2.0.3.jar`（拼音搜索，embed 进 jar）、`libs/unimixins-all-1.7.10-0.2.1.jar`（mixin 框架，dev 依赖不打包，运行时靠环境提供）、`libs/wheelchair-compat.jar`（兼容层预编译产物，jar 任务并入）
- `tools/`：`build-compat.js`+`gen-compat-config.js`（兼容层编译/注册表，另有 .ps1/.bat 壳）、`fetch-compat-libs.ps1`（拉兼容层依赖 jar 进 compat-libs/）、`extract-modmeta.py`（整合包 jar 只读提取逐 mod 硬证据，2026-12-01）+`check-modindex.py`（核对 `doc/mod-analysis/README.md` 表行与报告链接一致性）
- 配置 `wheelchair.cfg`：storage.maxProtoItemKB / protoBudgetKB、journey.enabled / keepNbtEnch（取出不扣）、energy.euToRf（默认 4）、ench.limitLevels；preInit 读入 `WheelchairMod` 静态字段
- GUI 五页，guiId 与容器一一对应：0 存储 `GuiStoragePage`/`ContainerStoragePage`、4 附魔 `GuiEnchPage`/`ContainerEnch`、5 手杖 `GuiStaffPage`/`ContainerStaff`、6 能源 `GuiEnergyPage`/`ContainerEnergy`、7 加速 `GuiAccelPage`/`ContainerAccel`；`openGui` 的 x 参数=网格行数，服务端（`proxy/CommonProxy`）与客户端（`proxy/ClientProxy`）都 clamp 3..10
- `client/GuiStoragePage`：动态行数 `rowsFor=(canvasH-200)/18`、vanilla 槽循环渲染、自绘按钮/滚动条/流体图标、BigCountRenderItem 全局数字缩写
- `client/SlotVirtual`+`VirtualSlotHost`：网格物品由 vanilla drawScreen 槽循环渲染（与背包同路径=颜色/高亮天然一致）；点击全在 GUI 拦截，`SlotVirtual.isItemValid` 恒 false，**永不落入 vanilla 槽协议**
- `inventory/ContainerStoragePage`：56 真实槽（0 合成结果、1..9 合成带、10..45 背包=46；46 拆解输入、47..55 拆解预览 3×3）；SlotBig（int max 堆叠）；客户端容器尾部追加虚拟槽
- `network/`：12 包 discriminator 0..11——0 PacketOpenTerminal(S) / 1 PacketStorageAction(S) / 2 PacketStorageSync(C) / 3 PacketEnchAction(S) / 4 PacketEnchBatch(S) / 5 PacketStaffCfg(S) / 6 PacketStaffDig(S) / 7 PacketStaffCfgSync(C) / 8 PacketEnergySync(C) / 9 PacketEnergyAction(S) / 10 PacketAccelSync(C) / 11 PacketAccelAction(S)，12+ 预留；netty 线程一切工作必须过 ServerTaskQueue/ClientTaskQueue
- `mixin/`：16 个 vanilla mixin（`mixins.wheelchair.json`：PacketBuffer 网络数量 VarInt、ItemStack NBT Count int、玩家/各容器 getInventoryStackLimit 上限、Container.slotClick 右键拿一半 `(stackSize+1)/2` 溢出防护+有界 retry、创造 C10 包与 `/give` 的 64 上限解除）+ **WheelchairMixinPlugin 让位**（类探测 `com.phasico.infinistack.InfiniStackMod`，在场则本模组与兼容层所有 mixin 全部不注入——同装不冲突）
- `src/compat/java/`：InfiniStack 兼容层移植（MIT，818 个源码文件；javac 1.8 独立编译，主树运行时反射加载 `wheelchair.compat.infinistack.helper.Configurables`）；注册表 `mixins.wheelchair.compat.json`（同一 plugin）
- `build.gradle`：`refMapPatches`+`patchRefMap` 手工补 refmap 条目（15 处 @Inject 目标成员的 SRG 签名——AP 链出不了这些 bare-name 映射），漏补的 jar 在 production 报 InvalidMixinException；**@Overwrite 已弃用清零**（production 易 InvalidMixinException），新 mixin 一律 `@Inject(HEAD, cancellable)`+`setReturnValue`
- `value/`：StorageData（uid→long count，`counts`/`resources` LinkedHashMap、quantify-first、10 万类型上限）、StorageProtos（NBT 原型独立文件 `wheelchair_storage_protos.dat`，单项 4KB、总量 1MB 预算）、StaffProfile（全局手杖配置，topMode 五态）、StaffDigTask（帧切片连锁挖掘）、EnergyMarkHub / AccelHub（存 overworld perWorldStorage，全服单份）、EnchCost / EnchDesc（附魔悬浮描述行，语言文件 `enchdesc.<name>`，缺 key 隐藏=mod 附魔优雅降级）/ PriceRegistry / ShopEdgeProvider / XpMath；`recipe/RecipeIndex`（反合成索引；wildcard 材料用 `getSubItems(tabAllSearch)` 展开变体）；`server/EnergyTick`（能源传输 tick 引擎）
- `prototype/`（三类子目录，2026-12-15 整理）：`pages/`=旧多页原型（index 目录页串联 storage/ench/farm/ranch/spawner/energy/accel/mobs/staff/settings + preview 多档画布 + sim.js/common.css/common.js 框架，互引同层零断链）；`redesign/`=重设计自包含单文件（redesign.html 六入口信息架构、redesign_mc.html MC 原生风可落码含生物仓库页）；`assets/`=手杖图标/预览 png。`sim.js`（v29）= 分辨率自适应模拟器共用框架，输入 res×缩放档(0自动/1/2/3)×Unicode×z 四元组，画布算法=ScaledResolution 构造函数逐行（2026-12-01 forgeBin javap 实证：中文语言或强制 Unicode 字体时奇数档≠1 强制 -1），10 个页面全部引用；`common.css` 抽公用样式（**逐条照抄 GuiStoragePage.java 并注明行号**）；`common.js` 仅剩 index.html 目录页在用（旧档位表已废）；storage 页 v30 画布构图；1 GUI px = `var(--z)` CSS px（URL `?z=N`，默认 2）；farm/ranch/spawner/mobs=计时器范式虚拟设施原型。原型未定稿不落游戏
- `modpack-test/`（未入库）：魔金-探秘整合包兼容实测环境——client `mods/`、production server `mcserver/mods/`、剔除项 `excluded*/`、静态对撞分析 `analyze.py`/`analysis.json`；整合包全量 production 冒烟已通过（2026-11-30）
- `doc/`（未入库）：`facility-design.md`=虚拟设施设计稿 v2（农场/牧场/刷怪塔=一套引擎三条产线，零硬编码表、运行时从真实对象推导，§9 待拍板）；`mod-analysis/`=魔金-探秘整合包 120 mod 逐个分析报告+`README.md` 索引（2026-12-01）

## 硬红线（违反即事故）

- MCP 名/Forge API 不凭记忆写——javap/forgeSrc 源码实证（本会话实证过：getFluidForFilledItem、getSubBlocks 的 tab 判定、GuiIngame.itemRenderer 是 static final 等）
- 服务端改 cursor 后必须 `p.updateHeldItem()`；一切玩家可控数值入口钳制上限
- 拆解输出槽 `isItemValid=false`+slotClick 白名单+takeIngredient 从**配方**聚合重算（三重防复制，结构不可绕）
- 批量合成必须在**单次 transferStackInSlot 内循环**完成（vanilla retrySlotClick 递归在 int max 材料下栈溢出，实证崩溃过）
- 布局常量集中在 GuiStoragePage 头部（`sbH=(rows-1)*18+16`、`chipY=GRID_Y+sbH+2`、`bandTop=chipY+13` ≡ 容器 `54+(rows-1)*18+16`，末行无尾隙，容器同公式同步）

## 现状（2026-12-15）与下一步

已交付：存储网格（存/取/搜索含拼音/排序四模式/过滤/NBT/滚动）、合成带（shift 批量合成+‹›配方冲突切换）、拆解带（变体循环/批量/全材料入背包）、流体（倒桶/空手借桶盛水/mB 单位）、经验瓶存经验、资源账本（uid 前缀 fluid:/gas:/aspect:/eu/rf/mana）、journey 模式（取出不扣存量）、NBT 原型独立存储；附魔页（目标槽+staged 数字框批量应用、单包提交全成或全不成 PacketEnchBatch、EnchantingPlus 公式计费 EnchCost、互斥 Shift 强制、上限 255、经验存取）；等价交换式定价 PriceRegistry+ShopEdgeProvider（合成/熔炉/IC2 机器/商店边定点传播，保底 1）；大堆叠全套（原可堆叠物 maxStackSize→int max，限 1 的工具/武器/盔甲不动；16 个 vanilla mixin；SlotBig+mixin 网络/NBT/背包；K/M/G 缩写）；**InfiniStack 兼容层**（同装自动让位）；手杖五态（Shift+右键任意处循环，物品名带模式后缀）：普通=挖掘/六形状/挖法三档（普通=相邻连通同类连锁、增强=范围内同类、挖空=范围内全部无 NBT 方块；帧切片、移动即停、掉落直入存储）、连锁挖矿、设置电力（设置电力态右键机器：标记→再点翻转存⇄取→三击取消）、整地（上方无 NBT 方块全清、下方空气/水填泥土至基岩）、加速（右键方块=区域标记、右键生物=单体标记，半径/倍率档位、剩余时长 -1 永久）；能源（电池/无限源/拉电销毁三方块+TE 已注册；EnergyMarkHub 全局单份 WorldSavedData：拆除自动取消、存=extract/offer+draw 入池、取=receive/inject 爬坡 32 起倍增（电池律防炸机）、RATE_WINDOW=20t 遥测、世界内标记渲染（存=呼吸半透明绿、取=恒定半透明红）、能源页 guiId 6）；加速系统（AccelHub：方块标记=中心+切比雪夫半径+倍率，范围内 TE 每刻多跑 rate-1 次 updateEntity、随机刻方块补 updateTick、EntityAgeable 只推 age/egg/wool 计时器，不碰 AI/寻路/物理/inLove；加速页 guiId 7）；RF(CoFH)+EU(IC2) 双协议，API 桩在 `src/main/java/cofh`、`src/main/java/ic2`；`/wheelchair` 命令（store/take/list/giveres/resdump/debugfill/decontest/mark，调试用 dump/bot/wcst/wce/wca/wcp）；O 键开窗；五页 GUI（存储/附魔/手杖/能源/加速）；**农场设施后端**（设计稿 v3：内存沙箱世界 `facility/SandboxWorld+Chunks+SaveHandler`，add/probe 时一次沙箱推熟采样、运行期 FacilityTick 每 period 真掷结算入库不建世界不 spawn 实体；A 形态 crop/tree/flower + B 形态 fruit 全通——manametal 棚架系 `BlockgrapeShelfs@1/2/3` → 葡萄/金葡萄/啤酒酒花，宿主 updateTick 范式泛化；`/wheelchair facility list|probe|add|remove|toggle|reseed|harvest`，FacilityHub 跨重启落盘；`AsjBiomeCompat` 启动时反射修复 ASJCore WEBiomeID 被占崩溃，零配置改动）；**牧场/刷怪塔 D 形态**（FORM_MOB 产线：`addMobLine` 同注册名合并 S+1、`resolveMob` 沙箱试杀求模板（大小写不敏感注册名）；`killOne` 每个体新建实体→成年→反射 recentlyHit=100（稀有掉落掷点）→ IShearable 剪毛→ `DamageSource.generic` 致命击杀→读 `capturedDrops`（forge onDeath 字节码实证：captureDrops 由 patch 自管 true→false，LivingDropsEvent 【总是】触发且 mod 改写直接进 capturedDrops，末尾 spawn 被沙箱拒绝=实体零泄漏）；击杀预算 64/tick 超出顺延；手杖普通态（topMode 0）右键生物=捕捉（实体 setDead、同注册名行 S+1、羊色变体固化）；EntityCow 子类行落地触发 R3 牛奶 INF（幂等）；`facility add mob <EntityList名>`（如 cow/Zombie/MushroomCow）命令级入口；production 整合包实测 10 项通：probe 8ms/建行/R3 取不空/harvest 入库/同名合并 S=2/Sheep 剪毛+击杀（manametal 掉落改写生效=LivingDropsEvent 兼容实证）/Zombie/MushroomCow infMilk/10s 自动周期结算（beef 21→36 自动增长）；dev runClient 端到端补测通：纯 vanilla 环境（移走 eclipse/mods 防崩 angelica）桥 /useentity 发真 C02 交互包——手杖普通态右键捕羊 S=1、再捕 S=2 合并、捕牛建行+R3 触发（聊天反馈+list 显示 milk_bucket@0x∞）、二次 useentity 无捕捉消息=实体已 setDead、羊行周期自动产出 10 羊毛入库））；**存储无限化**（INF=Long.MAX_VALUE 哨兵：R1 水桶存量≥2→水桶 INF；R2 水 INF+岩浆≥1→stone/cobblestone INF；取数不扣、存数饱和回 INF、跨重启落盘；withdraw/takeRes 全取出路径短路，deposit 尾部 O(1) 触发；命令/GUI 显示 ∞；R3 牛奶 INF=牧场有牛时接）；**AE2 存储桥**（`wheelchair/ae/` Handler+Inventory + `item/ItemAeCell`（`wheelchair:ae_cell`，/give 取）：ME 网络读写轮椅存储——inject→deposit、extract→withdraw（INF 取不空）、available→counts 映射（INF→Long.MAX/2 防 AE2 自算 ladd 溢出）；`appeng/api` 桩 15 文件（cofh/ic2 同款：运行时真 AE2 类先加载，实测 AEApi.instance 解析到真类）；注册在 init 期，AE2 缺席 try/catch 静默跳过；`/wheelchair aecell list|inject|extract` 验证钩子，production 三路实测通含 ∞ 显示）。R3 牛奶 INF 已随牧场落地接通；**生物仓库 P1（mob-store）**：FacilityLine mob 行加 `captives` 全量 NBT 快照列（捕捉时 `writeToNBT`+手补 `id` 键，血量/装备/CustomName/羊色全保；捕捉行不变式 S==caps；旧档无快照→S=0+error 响亮标记不静默）；mob 行无上限（D3 拍板，cap=MAX_VALUE）；`FacilitySampler.releaseMob` 尾部 pop 快照→`createEntityFromNBT` 真实世界回放（覆写落点；S=0 且 caps 空且无 error→删行防空行白产）；`/wheelchair facility release <注册名> [n|all]` 命令（需玩家锚点；命令产线行无快照拒绝取出）；dev 桥端到端全绿：捕羊 S=1、快照落盘 CustomName/Color 保真、roundtrip（release→再捕→名字仍在）、release all 行删、断源报错；设计稿 doc/mob-store-design.md（D1-D4 全拍板，P2 GUI guiId 8 待做）；快照瘦身+保险丝（同日）：瞬态键黑名单 11 键（Pos/Motion/Rotation/Fire/Air/FallDistance/OnGround/HurtTime/AttackTime/DeathTime/PortalCooldown 落盘去除，31→20 键/只，体积 -35%）、cfg `facility.mobSnapshotCap` 默认 65536（超限响亮拒捕，MAX_VALUE=无上限）、命令 add mob 并入快照行改拒绝（保 S==caps 不变式）

未完：NEI 联动未迁（源码零引用）；旧树测试套件（tools/104 点）未迁（本树无 src/test）；能源方块配方未落码（全树唯一 addRecipe=手杖）；EU 第三方机器（IC2 电炉/打粉机 inject）手测未记录；手杖贴图 24×24 手持视角未调；设施 GUI 未落码（原型 farm/ranch/spawner 已有）；手杖捕捉生物的客户端交互已实测（dev 纯 vanilla 环境桥 C02 真路径全绿）；mob 击杀预算顺延路径未实测（需单 tick >64 个体）；INF 的 GUI ∞ 徽标未实测（runClient 崩 angelica）；R1 阈值 1 桶负例未实测（无法清污染存量）；AE 桥真 ME 网络（Drive/终端/自动合成）端到端未实测（命令级三路已验），cell 顶贴图借 AE2 贴图反射无专属贴图，getAvailableItems 全量映射 10 万类型性能未压测。设计稿 v2 `doc/facility-design.md`、v3 `doc/facility-design-v3.md`（沙箱采样方案，§9 待拍板）。机器配置独立页已砍（方向/速率全部并入能源页+手杖手势）。

## 教训（2026-10-25）

- **TE 必须 GameRegistry.registerTileEntity**：不注册 FML 的 writeToNBT 钩子抛 "missing a mapping"（generator 块保存时炸）——generator/sink/battery 三 TE 已补
- **runClient 锁 build/libs jar**：dev 客户端跑着时 `gradlew build` 的 reobf 阶段 FileSystemException——build 前先杀客户端
- python heredoc 写 bat：路径 `\natives` 的 `\n` 在 python 源码里变真换行切断 bat 行——用 os.path.join 拼，不手写反斜杠
- **（2026-11-30）@Overwrite 在 production 报 InvalidMixinException**：AP 链出不了 @Overwrite 成员的 refmap 格式——16 个 mixin 全量改 `@Inject(HEAD, cancellable)`+`setReturnValue` 后 production 冒烟通过；新 mixin 禁用 @Overwrite
- **（2026-11-30）Mac runClient 必须 x86_64 JDK**：aarch64 JDK 起不来（LWJGL2 natives 无 arm64）——项目 `.jdks/jdk8u514-b01`（Temurin 8 x86_64，Rosetta 跑）；dev 整合包实测=整合包 jar 塞 `eclipse/mods/` 后 runClient 跑通
- **（2026-12-04）纯字段构造的 World 集合/rand 全 null**：生产环境里 1.7.10 `World` 构造器的集合初始化段实测未生效（`loadedEntityList`/`worldAccesses`/`rand` null），setBlock 在 `markBlockForUpdate` NPE——SandboxWorld 构造后手动补齐；实体一律拒绝（`spawnEntityInWorld` false）
- **（2026-12-04）B 形态 uid 必须传宿主不是果实**：manametal 葡萄宿主是棚架 `BlockgrapeShelfs`（注册名带 s），meta 1/2/3=葡萄/金葡萄/啤酒酒花；probe 传果实方块 `Grape@0` 会 512 次全空误报不支持
