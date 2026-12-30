# CarliberMod — carliber的跳过人生 mod

Minecraft **1.7.10**（Forge 10.13.4.1614）作弊/便利向模组。核心是一套网络式存储终端，围绕它做了合成/拆解、附魔、能源、加速、大堆叠与多功能手杖。

按 **O 键**打开终端（可在按键设置里改），五大页面：存储 / 附魔 / 能源 / 加速 / 手杖。

## 功能

**存储终端**
- 网络式存储：存入/取出/ Shift 批量，物品数字缩写（K/M/G）
- 搜索：中文拼音首字母（基于 TinyPinyin）、NBT 过滤
- 排序四种模式 + 分类过滤
- 合成带：Shift 批量合成、‹› 切换同名配方冲突
- 拆解带：反合成索引，变体循环、批量拆解
- 流体：桶倒取、空手借桶盛水，mB 单位显示
- 经验瓶：存取经验

**附魔页**
- 目标槽 + 分级数字框批量应用
- 互斥附魔 Shift 强制
- 突破原版等级上限、经验存取

**大堆叠**
- 可堆叠物品上限提升至 int 最大值（背包/箱子/网络全链路）
- 全套 vanilla 容器覆盖：熔炉/箱子/双箱/发射器/漏斗/酿造台/矿车箱/合成格/大箱子
- 防护：右键拿一半的 int 溢出、shift 搬运递归栈溢出（有界循环替代）
- K/M/G 数字缩写渲染；创造物品栏/`/give` 上限解除
- **InfiniStack 兼容层**（MIT 移植，`src/compat/java` 818 个 mixin）：AE2/GT/IC2/Botania/Railcraft/Thaumcraft/CoFH/EnderIO 等 30+ mod 的大堆叠适配；检测到 InfiniStack 在场时自动全部让位，同装不冲突
- 作物/甘蔗随机刻生长、生物计时器（幼崽长大/鸡下蛋/羊长毛）加速见「加速」节

**手杖（顶模式五态，Shift+右键循环）**
- **普通**：挖掘 / 六种形状 / 挖法三档（普通=相邻连通同类连锁、增强=范围内同类、挖空=范围内全部无NBT方块）
- **连锁挖矿**：BFS 洪泛同类，连锁采集自动收拢掉落
- **设置电力**：右键标记任意能源机器存/取（RF+EU 双协议），再点翻转方向、三击取消；取电爬坡防炸机
- **整地**：右键（含空气）对脚下区块整平——上方无 NBT 方块全清（掉落进存储），下方空气/水填泥土直到基岩
- **加速**：右键方块=区域标记（半径/倍率档位可调，左键放大右键缩小），右键生物=单体标记；范围内机器附加 tick、作物随机刻加速、动物计时器推进；标记带剩余时长（-1 永久），到期/拆除自动消失
- 时运/精准、范围、加速时长在手杖页配置

**能源系统**
- 电池 / 无限源 / 拉电销毁测试方块
- 手杖标记机器：存（呼吸绿）/ 取（恒定红）能量入池，世界内标记渲染（持手杖对应模式时显示）
- RF（CoFH）+ EU（IC2）双协议，逐机速率遥测 20t 窗口
- 能源页 GUI：电量/行列表（色块+名+协议徽标+坐标+速率/t+X 取消/滚轮）

**加速页**
- 标记列表：方块区（蓝）/生物（黄），每行剩余时间+独立负载
- 档位：半径 1/2/4/8/16、倍率 ×2…×256（左键加右键减）
- 全局开关 + 总负载显示（Σ覆盖×(倍率-1) 次/t）

## 安装依赖

| 依赖 | 说明 |
|---|---|
| Minecraft 1.7.10 + Forge 10.13.4.1614 | 平台 |
| UniMixins 0.2.x | mixin 运行时（本模组 jar 仅声明 TweakClass，框架由环境提供） |

## 构建

```bash
./gradlew build        # Linux/macOS
gradlew.bat build      # Windows
```

- 需要 **JDK 8**
- `libs/` 内置 TinyPinyin（embed 进 jar）、UniMixins（dev 类路径）、`carliber-compat.jar`（兼容层预编译产物）
- 改动兼容层源码（`src/compat/java/`）后：`node tools/build-compat.js` 重编译 → `node tools/gen-compat-config.js` 重生成注册表
- 缺编译依赖的兼容 mixin 记录在 `ref/compat-fail-list.txt`（对应 mod jar 放入 `compat-libs/` 重跑脚本即自动编入）
- 产物：`build/libs/CarliberMod-<version>.jar`
- 开发调试：`./gradlew runClient`（运行目录为 `eclipse/`）

## 开发说明

- 主源码 `-source 1.6`，兼容层独立 javac 1.8 编译（`tools/build-compat.js`）
- vanilla mixin：网络 VarInt、NBT Count int、各类库存上限、容器算术防护；`build.gradle` 的 refMapPatches 手工补 `@Overwrite`/`@ModifyConstant` 成员的 SRG 映射（production 教训）
- 调试桥（可选）：`eclipse/config/carliber_debug.enable` 开启后 HTTP `127.0.0.1:8123` 提供 /state /screenshot /chat 等端点，配合 `/carliber bot` 子命令可自动化测试容器操作
- GUI 规格原型见 `prototype/terminal.html`（CSS px = GUI px × 3，唯一规格文档）
- 参考实现：`ref/InfiniStack`（上游源码 clone）、归档树 `../wheelchair-next-archive-20261024`（UselessMod/AE2/Mekanism 等）
